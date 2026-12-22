package ai.signalboost.measurement

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automated verification of `SBA-0006` data-consumption and cooperative-cancellation
 * budget guardrails (`docs/phase0/MEASUREMENT_PROTOTYPE_PLAN.md` Sec 10).
 *
 * Physical-device battery (`dumpsys batterystats`) and 30-minute idle checks remain
 * gated on `SBA-0002` physical Android hardware.
 */
class Sba0006BudgetVerificationTest {

    @Test
    fun `Quick Health Check and Standard Full Diagnosis stay within SBA-0006 data budgets`() {
        val quickHealthConfig = MeasurementConfig(
            downloadPayloadBytes = 0L,
            uploadPayloadBytes = 0L,
            rttSampleCount = 10,
            rttTimeoutMs = 2_500L,
            dnsProbeHost = MeasurementConfig.DEFAULT_DNS_PROBE_HOST,
            maxDurationMs = 5_000L
        )
        val quickRange = quickHealthConfig.estimateDataUsageRangeMb()
        assertTrue(
            "Quick Health Check upper bound (${quickRange.endInclusive} MB) must be <= 0.25 MB",
            quickRange.endInclusive <= 0.25
        )

        val standardRange = MeasurementConfig.DEFAULT.estimateDataUsageRangeMb()
        assertTrue(
            "Standard Full Diagnosis typical upper bound (${standardRange.endInclusive} MB) must be <= 15.0 MB",
            standardRange.endInclusive <= 15.0
        )
        assertTrue(
            "Standard Full Diagnosis must stay well below 40.0 MB hard cap",
            standardRange.endInclusive <= 40.0
        )
    }

    @Test
    fun `live HTTP Standard Full Diagnosis actual bytes fall within pre-test disclosure range`() = runBlocking {
        val server = startLocalProbeServer(trickleDownload = false)
        try {
            val endpoint = MeasurementEndpoint(
                endpointId = "ep-budget-local",
                region = "uz-central-sim",
                protocol = "HTTP",
                baseUrl = "http://127.0.0.1:${server.address.port}",
                healthy = true
            )
            val config = MeasurementConfig.DEFAULT.copy(dnsProbeHost = "localhost", warmUpMs = 0L)
            val disclosedRangeMb = config.estimateDataUsageRangeMb()

            val engine = PerformanceMeasurementEngine(
                transport = JvmHttpProbeTransport(),
                activeTransportProvider = ActiveTransportProvider { NetworkTransport.WIFI }
            )
            val result = engine.runMeasurement(
                sessionId = "sba0006-budget-std",
                endpoint = endpoint,
                config = config
            )

            assertEquals(MeasurementStatus.COMPLETED, result.status)
            assertTrue(QualityFlag.VALID in result.qualityFlags)

            val actualPayloadMb = (result.bytesDownloaded + result.bytesUploaded) / MeasurementConfig.BYTES_PER_MEGABYTE
            assertTrue(
                "Actual payload ($actualPayloadMb MB) must be >= disclosed min (${disclosedRangeMb.start} MB) - 0.05 MB probe margin",
                actualPayloadMb >= disclosedRangeMb.start - 0.05
            )
            assertTrue(
                "Actual payload ($actualPayloadMb MB) must be <= disclosed max (${disclosedRangeMb.endInclusive} MB)",
                actualPayloadMb <= disclosedRangeMb.endInclusive
            )
            assertTrue(
                "Actual payload ($actualPayloadMb MB) must be <= 15.0 MB typical budget",
                actualPayloadMb <= 15.0
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `real HTTP cancellation aborts within 500 ms and stops byte growth`() = runBlocking {
        val downloadStarted = CompletableDeferred<Unit>()
        val server = startLocalProbeServer(
            trickleDownload = true,
            onDownloadFirstChunk = { downloadStarted.complete(Unit) }
        )
        try {
            val endpoint = MeasurementEndpoint(
                endpointId = "ep-cancel-local",
                region = "uz-central-sim",
                protocol = "HTTP",
                baseUrl = "http://127.0.0.1:${server.address.port}",
                healthy = true
            )
            val config = MeasurementConfig(
                downloadPayloadBytes = 5_000_000L,
                uploadPayloadBytes = 2_000_000L,
                rttSampleCount = 5,
                rttTimeoutMs = 2_000L,
                dnsProbeHost = "localhost",
                maxDurationMs = 20_000L
            )

            val engine = PerformanceMeasurementEngine(
                transport = JvmHttpProbeTransport(),
                activeTransportProvider = ActiveTransportProvider { NetworkTransport.WIFI }
            )

            var result: PerformanceMeasurement? = null
            val job = launch {
                result = engine.runMeasurement(
                    sessionId = "sba0006-cancel",
                    endpoint = endpoint,
                    config = config
                )
            }

            withTimeout(5_000L) {
                downloadStarted.await()
            }
            val cancelStartNanos = System.nanoTime()
            job.cancelAndJoin()
            val cancelElapsedMs = (System.nanoTime() - cancelStartNanos) / 1_000_000.0

            assertTrue(
                "Cancel-to-idle latency ($cancelElapsedMs ms) must be < 500 ms (SBA-0006)",
                cancelElapsedMs < 500.0
            )
            val captured = result!!
            assertEquals(MeasurementStatus.CANCELLED, captured.status)
            assertTrue(QualityFlag.CANCELLED in captured.qualityFlags)
            assertTrue(
                "Cancelled download must stop well before 5 MB target (actual=${captured.bytesDownloaded})",
                captured.bytesDownloaded < 5_000_000L
            )
            assertEquals(0L, captured.bytesUploaded)
        } finally {
            server.stop(0)
        }
    }

    private fun startLocalProbeServer(
        trickleDownload: Boolean,
        onDownloadFirstChunk: () -> Unit = {}
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()

        server.createContext("/health") { exchange ->
            exchange.responseHeaders.add("Cache-Control", "no-store")
            val body = """{"status":"UP"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        server.createContext("/probe/rtt") { exchange ->
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(200, if (exchange.requestMethod.equals("HEAD", true)) -1 else 0)
            exchange.close()
        }

        server.createContext("/probe/download") { exchange ->
            val rawBytes = exchange.requestURI.rawQuery
                ?.split("&")
                ?.firstOrNull { it.startsWith("bytes=") }
                ?.substringAfter("bytes=")
                ?.toLongOrNull() ?: 0L
            val targetBytes = rawBytes.coerceIn(0L, 10_000_000L)
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(200, targetBytes)

            val chunk = ByteArray(16_384)
            var remaining = targetBytes
            var first = true
            try {
                exchange.responseBody.use { out ->
                    while (remaining > 0L) {
                        val toWrite = minOf(remaining, chunk.size.toLong()).toInt()
                        out.write(chunk, 0, toWrite)
                        out.flush()
                        if (first) {
                            first = false
                            onDownloadFirstChunk()
                        }
                        remaining -= toWrite
                        if (trickleDownload) {
                            Thread.sleep(40L)
                        }
                    }
                }
            } catch (_: Exception) {
                // Expected when client closes socket on cancellation
            }
        }

        server.createContext("/probe/upload") { exchange ->
            var total = 0L
            val buffer = ByteArray(16_384)
            exchange.requestBody.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                }
            }
            val body = """{"bytesReceived":$total}""".toByteArray()
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        server.start()
        return server
    }
}
