package ai.signalboost.measurement

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Serializable
data class Sba0005PrototypeEvidence(
    val taskId: String = "SBA-0005",
    val environment: String,
    val methodVersion: String = "perf-1.0.0",
    val primaryBatch: PrototypeBatchSummary,
    val secondaryBatch: PrototypeBatchSummary,
    val endpointBias: PrototypeEndpointBias,
    val notes: String
)

class Sba0005RepeatabilityPrototypeTest {

    companion object {
        private val prettyJson = Json { prettyPrint = true }
    }

    @Test
    fun `RepeatabilityAnalyzer computes exact median IQR relative spread and endpoint bias`() {
        val primaryRuns = listOf(10.0, 20.0, 30.0, 40.0, 50.0).mapIndexed { idx, rtt ->
            PerformanceMeasurement(
                measurementId = "p-$idx",
                sessionId = "s-p-$idx",
                endpointId = "ep-primary",
                endpointRegion = "uz-central",
                startedAtIso = "2026-12-22T08:00:00Z",
                completedAtIso = "2026-12-22T08:00:05Z",
                downloadBps = 20_000_000L + idx * 1_000_000L,
                uploadBps = 10_000_000L,
                latencyMs = rtt,
                latencySampleCount = 10,
                jitterMs = 4.0 + idx,
                jitterMethod = "CONSECUTIVE_ABS_DIFF_MEAN",
                dnsDurationMs = 12.0 + idx,
                dnsResolverPath = "system-dns",
                bytesDownloaded = 1_000_000L,
                bytesUploaded = 500_000L,
                status = MeasurementStatus.COMPLETED,
                qualityFlags = setOf(QualityFlag.VALID)
            )
        }
        val secondaryRuns = listOf(50.0, 60.0, 70.0).mapIndexed { idx, rtt ->
            PerformanceMeasurement(
                measurementId = "s-$idx",
                sessionId = "s-s-$idx",
                endpointId = "ep-secondary",
                endpointRegion = "eu-central",
                startedAtIso = "2026-12-22T08:01:00Z",
                completedAtIso = "2026-12-22T08:01:05Z",
                downloadBps = 15_000_000L,
                uploadBps = 8_000_000L,
                latencyMs = rtt,
                latencySampleCount = 10,
                jitterMs = 8.0,
                jitterMethod = "CONSECUTIVE_ABS_DIFF_MEAN",
                dnsDurationMs = 14.0,
                dnsResolverPath = "system-dns",
                bytesDownloaded = 1_000_000L,
                bytesUploaded = 500_000L,
                status = MeasurementStatus.COMPLETED,
                qualityFlags = setOf(QualityFlag.VALID)
            )
        }

        val primarySummary = PrototypeRepeatabilityAnalyzer.summarizeBatch("REP-UNIT-01", primaryRuns)
        val secondarySummary = PrototypeRepeatabilityAnalyzer.summarizeBatch("REP-UNIT-02", secondaryRuns)

        assertEquals(5, primarySummary.totalRuns)
        assertEquals(5, primarySummary.completedRuns)
        assertEquals(5, primarySummary.validRuns)
        assertEquals(7_500_000L, primarySummary.totalBytesTransferred)
        assertEquals(1_500_000L, primarySummary.maxSingleRunBytes)

        val rtt = primarySummary.latencyMs!!
        assertEquals(10.0, rtt.min, 1e-6)
        assertEquals(20.0, rtt.p25, 1e-6)
        assertEquals(30.0, rtt.median, 1e-6)
        assertEquals(40.0, rtt.p75, 1e-6)
        assertEquals(20.0, rtt.iqr, 1e-6)
        assertEquals(20.0 / 30.0, rtt.relativeSpread!!, 1e-6)

        val bias = PrototypeRepeatabilityAnalyzer.compareEndpoints(primarySummary, secondarySummary)
        val latencyDelta = bias.latencyMsDelta!!
        assertEquals(30.0, latencyDelta.primaryMedian, 1e-6)
        assertEquals(60.0, latencyDelta.secondaryMedian, 1e-6)
        assertEquals(30.0, latencyDelta.absoluteDelta, 1e-6)
        assertEquals(100.0, latencyDelta.relativeDeltaPct!!, 1e-6)
    }

    @Test
    fun `live HTTP repeatability and endpoint bias prototype (K=10 primary, K=5 secondary)`() = runBlocking {
        val primaryServer = startProbeHttpServer(rttDelayMs = 12L)
        val secondaryServer = startProbeHttpServer(rttDelayMs = 45L)
        try {
            val primaryEndpoint = MeasurementEndpoint(
                endpointId = "ep-local-primary",
                region = "uz-central-sim",
                protocol = "HTTP",
                baseUrl = "http://127.0.0.1:${primaryServer.address.port}",
                healthy = true
            )
            val secondaryEndpoint = MeasurementEndpoint(
                endpointId = "ep-local-secondary",
                region = "eu-central-sim",
                protocol = "HTTP",
                baseUrl = "http://127.0.0.1:${secondaryServer.address.port}",
                healthy = true
            )

            val engine = PerformanceMeasurementEngine(
                transport = JvmHttpProbeTransport(),
                activeTransportProvider = ActiveTransportProvider { NetworkTransport.WIFI }
            )

            // Bounded prototype payload so 15 runs execute quickly & deterministically in CI/local JVM
            val config = MeasurementConfig(
                downloadPayloadBytes = 256_000L,
                uploadPayloadBytes = 128_000L,
                rttSampleCount = 10,
                rttTimeoutMs = 2_000L,
                dnsProbeHost = "localhost",
                maxDurationMs = 15_000L,
                warmUpMs = 0L
            )

            val primaryRuns = (1..10).map { idx ->
                engine.runMeasurement(
                    sessionId = "sba0005-p-$idx",
                    endpoint = primaryEndpoint,
                    config = config
                )
            }
            val secondaryRuns = (1..5).map { idx ->
                engine.runMeasurement(
                    sessionId = "sba0005-s-$idx",
                    endpoint = secondaryEndpoint,
                    config = config
                )
            }

            primaryRuns.forEach { run ->
                assertEquals(MeasurementStatus.COMPLETED, run.status)
                assertTrue(QualityFlag.VALID in run.qualityFlags)
                assertEquals(10, run.latencySampleCount)
                assertEquals("CONSECUTIVE_ABS_DIFF_MEAN", run.jitterMethod)
                assertEquals(256_000L, run.bytesDownloaded)
                assertEquals(128_000L, run.bytesUploaded)
            }
            secondaryRuns.forEach { run ->
                assertEquals(MeasurementStatus.COMPLETED, run.status)
                assertTrue(QualityFlag.VALID in run.qualityFlags)
                assertEquals(10, run.latencySampleCount)
            }

            val primarySummary = PrototypeRepeatabilityAnalyzer.summarizeBatch("REP-JVM-01", primaryRuns)
            val secondarySummary = PrototypeRepeatabilityAnalyzer.summarizeBatch("REP-JVM-02", secondaryRuns)
            val bias = PrototypeRepeatabilityAnalyzer.compareEndpoints(primarySummary, secondarySummary)

            assertNotNull(primarySummary.downloadMbps)
            assertNotNull(primarySummary.uploadMbps)
            assertNotNull(primarySummary.latencyMs)
            assertNotNull(primarySummary.jitterMs)
            assertNotNull(primarySummary.dnsDurationMs)
            assertTrue(
                "Secondary endpoint RTT should exceed primary by >= 15 ms (actual=${bias.latencyMsDelta?.absoluteDelta})",
                (bias.latencyMsDelta?.absoluteDelta ?: 0.0) >= 15.0
            )

            val evidencePath = System.getenv("SBA0005_EVIDENCE_PATH")
                ?: System.getProperty("sba0005.evidencePath")
            if (!evidencePath.isNullOrBlank()) {
                val evidence = Sba0005PrototypeEvidence(
                    environment = "Windows JVM (JDK ${System.getProperty("java.version")}), local HttpServer loopbacks (12ms vs 45ms RTT)",
                    primaryBatch = primarySummary,
                    secondaryBatch = secondarySummary,
                    endpointBias = bias,
                    notes = "Prototype verification of JvmHttpProbeTransport + PerformanceMeasurementEngine + RepeatabilityAnalyzer with K=10 primary and K=5 secondary runs; physical OEM cellular/Wi-Fi batches REP-01..REP-04 remain gated on SBA-0002 physical devices."
                )
                val json = prettyJson.encodeToString(evidence)
                val outFile = File(evidencePath)
                outFile.parentFile?.mkdirs()
                outFile.writeText(json + "\n")
            }
        } finally {
            primaryServer.stop(0)
            secondaryServer.stop(0)
        }
    }

    private fun startProbeHttpServer(rttDelayMs: Long): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()

        server.createContext("/health") { exchange ->
            exchange.responseHeaders.add("Cache-Control", "no-store")
            val body = """{"status":"UP"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        server.createContext("/probe/rtt") { exchange ->
            Thread.sleep(rttDelayMs)
            exchange.responseHeaders.add("Cache-Control", "no-store")
            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                exchange.sendResponseHeaders(200, -1)
            } else {
                exchange.sendResponseHeaders(200, 0)
            }
            exchange.close()
        }

        server.createContext("/probe/download") { exchange ->
            val requestedBytes = parseBytesQuery(exchange)
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(200, requestedBytes)
            val chunk = ByteArray(16_384)
            var remaining = requestedBytes
            exchange.responseBody.use { out ->
                while (remaining > 0L) {
                    val toWrite = minOf(remaining, chunk.size.toLong()).toInt()
                    out.write(chunk, 0, toWrite)
                    remaining -= toWrite
                }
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

    private fun parseBytesQuery(exchange: HttpExchange): Long {
        val query = exchange.requestURI.rawQuery ?: return 0L
        val raw = query.split("&")
            .firstOrNull { it.startsWith("bytes=") }
            ?.substringAfter("bytes=")
            ?.toLongOrNull()
        return (raw ?: 0L).coerceIn(0L, 10_000_000L)
    }
}
