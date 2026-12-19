package ai.signalboost.app.platform

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.time.Instant
import java.util.UUID
import kotlin.math.abs

enum class ProbeStep {
    IDLE,
    COLLECTING_RADIO,
    MEASURING_DNS,
    MEASURING_LATENCY,
    MEASURING_THROUGHPUT,
    MEASURING_UPLOAD,
    EVALUATING_RULES
}

/**
 * Decoupled performance probe contract so `:mobile:measurement` can be plugged in
 * seamlessly without coupling UI to a specific engine implementation.
 */
interface PerformanceProbeRunner {
    val estimatedDataUsageLabel: String
    val estimatedDataUsageRangeMb: ClosedFloatingPointRange<Double>
        get() = 2.0..5.0

    suspend fun measure(
        sessionId: String,
        excludeEndpointId: String? = null,
        onStep: (ProbeStep) -> Unit = {}
    ): PerformanceMeasurement
}

data class QuickProbeConfig(
    val endpointId: String = "edge-cf-quick-1",
    val endpointRegion: String = "global-anycast",
    val dnsProbeHost: String = "speed.cloudflare.com",
    val rttProbeUrl: String = "https://connectivitycheck.gstatic.com/generate_204",
    val downloadProbeUrl: String = "https://speed.cloudflare.com/__down?bytes=2000000",
    val rttSampleCount: Int = 5,
    val maxDownloadBytes: Long = 2_000_000L,
    val connectTimeoutMs: Int = 5_000,
    val readTimeoutMs: Int = 6_000,
    val estimatedDataUsageLabel: String = "~2–5 MB"
)

/**
 * Cancellable lightweight HTTP DNS + RTT/jitter + capped download probe (FR-PERF-007, FR-PERF-008).
 * Detects mid-test transport changes (TRANSPORT_CHANGED) before vs after execution.
 * Returns canonical PerformanceMeasurement with explicit method versions and quality flags.
 */
class QuickLocalPerformanceProbe(
    private val transportProvider: () -> NetworkTransport,
    private val config: QuickProbeConfig = QuickProbeConfig()
) : PerformanceProbeRunner {

    companion object {
        const val TEST_METHOD_VERSION = "quick-http-1.0.0"
        const val JITTER_METHOD = "mean_abs_consecutive_diff_https_rtt"
        const val PACKET_LOSS_METHOD = "https_probe_failure_ratio"
        const val DNS_RESOLVER_PATH = "os_default_inetaddress"
    }

    override val estimatedDataUsageLabel: String
        get() = config.estimatedDataUsageLabel

    override suspend fun measure(
        sessionId: String,
        excludeEndpointId: String?,
        onStep: (ProbeStep) -> Unit
    ): PerformanceMeasurement = withContext(Dispatchers.IO) {
        val measurementId = "perf-${UUID.randomUUID().toString().take(8)}"
        val startedAtIso = Instant.now().toString()
        val transportBefore = transportProvider()
        val flags = linkedSetOf<QualityFlag>()

        var dnsDurationMs: Double? = null
        val rttSamples = mutableListOf<Double>()
        var rttFailures = 0
        var downloadBps: Long? = null
        var bytesDownloaded = 0L
        var hadTimeout = false
        var endpointUnhealthy = false

        try {
            // 1. DNS lookup timing
            currentCoroutineContext().ensureActive()
            onStep(ProbeStep.MEASURING_DNS)
            val dnsStartNs = System.nanoTime()
            runCatching {
                InetAddress.getByName(config.dnsProbeHost)
            }.onSuccess {
                dnsDurationMs = (System.nanoTime() - dnsStartNs) / 1_000_000.0
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (err is SocketTimeoutException) hadTimeout = true
            }

            // 2. HTTPS RTT + Jitter + Probe Failure Ratio
            currentCoroutineContext().ensureActive()
            onStep(ProbeStep.MEASURING_LATENCY)
            for (i in 0 until config.rttSampleCount) {
                currentCoroutineContext().ensureActive()
                val conn = (URL(config.rttProbeUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    instanceFollowRedirects = false
                    useCaches = false
                    connectTimeout = config.connectTimeoutMs
                    readTimeout = config.readTimeoutMs
                    setRequestProperty("Connection", "close")
                    setRequestProperty("Cache-Control", "no-cache")
                }
                val startNs = System.nanoTime()
                val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                    if (it != null) runCatching { conn.disconnect() }
                }
                try {
                    val code = conn.responseCode
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                    if (code in 200..399) {
                        rttSamples += elapsedMs
                    } else if (code >= 500) {
                        endpointUnhealthy = true
                        rttFailures++
                    } else {
                        rttFailures++
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: SocketTimeoutException) {
                    hadTimeout = true
                    rttFailures++
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    rttFailures++
                } finally {
                    cancelHandle?.dispose()
                    conn.disconnect()
                }
            }

            // 3. Cancellable bounded download throughput sample (stays well within 2-5 MB)
            currentCoroutineContext().ensureActive()
            onStep(ProbeStep.MEASURING_THROUGHPUT)
            val dlConn = (URL(config.downloadProbeUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                useCaches = false
                connectTimeout = config.connectTimeoutMs
                readTimeout = config.readTimeoutMs
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Accept-Encoding", "identity")
            }
            val dlCancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                if (it != null) runCatching { dlConn.disconnect() }
            }
            try {
                val code = dlConn.responseCode
                if (code in 200..299) {
                    val buffer = ByteArray(16 * 1024)
                    val dlStartNs = System.nanoTime()
                    dlConn.inputStream.use { stream ->
                        while (bytesDownloaded < config.maxDownloadBytes) {
                            currentCoroutineContext().ensureActive()
                            val remaining = (config.maxDownloadBytes - bytesDownloaded).toInt()
                            val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
                            if (read <= 0) break
                            bytesDownloaded += read
                        }
                    }
                    val dlElapsedSec = (System.nanoTime() - dlStartNs) / 1_000_000_000.0
                    if (bytesDownloaded > 0L && dlElapsedSec > 0.0) {
                        downloadBps = ((bytesDownloaded * 8.0) / dlElapsedSec).toLong()
                    }
                } else if (code >= 500) {
                    endpointUnhealthy = true
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: SocketTimeoutException) {
                hadTimeout = true
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                if (bytesDownloaded == 0L && rttSamples.isEmpty()) {
                    endpointUnhealthy = true
                }
            } finally {
                dlCancelHandle?.dispose()
                dlConn.disconnect()
            }
        } catch (ce: CancellationException) {
            val transportAfterCancel = transportProvider()
            val cancelFlags = linkedSetOf(QualityFlag.CANCELLED)
            if (transportBefore != transportAfterCancel) {
                cancelFlags += QualityFlag.TRANSPORT_CHANGED
            }
            return@withContext PerformanceMeasurement(
                measurementId = measurementId,
                sessionId = sessionId,
                testMethodVersion = TEST_METHOD_VERSION,
                endpointId = config.endpointId,
                endpointRegion = config.endpointRegion,
                protocol = "HTTPS",
                startedAtIso = startedAtIso,
                completedAtIso = Instant.now().toString(),
                downloadBps = null,
                uploadBps = null,
                latencyMs = null,
                latencySampleCount = rttSamples.size,
                jitterMs = null,
                jitterMethod = JITTER_METHOD,
                packetLossRatio = null,
                packetLossMethod = PACKET_LOSS_METHOD,
                dnsDurationMs = dnsDurationMs,
                dnsResolverPath = DNS_RESOLVER_PATH,
                bytesDownloaded = bytesDownloaded,
                bytesUploaded = 0L,
                status = MeasurementStatus.CANCELLED,
                qualityFlags = cancelFlags
            )
        }

        val transportAfter = transportProvider()
        if (transportBefore != transportAfter) {
            flags += QualityFlag.TRANSPORT_CHANGED
        }
        if (endpointUnhealthy) {
            flags += QualityFlag.ENDPOINT_UNHEALTHY
        }
        if (hadTimeout) {
            flags += QualityFlag.TIMEOUT
        }
        if (rttSamples.size in 1 until 3) {
            flags += QualityFlag.LOW_SAMPLE_COUNT
        }

        val latencyMs = computeMedian(rttSamples)
        val jitterMs = computeConsecutiveJitter(rttSamples)
        val totalAttempts = rttSamples.size + rttFailures
        val lossRatio = if (totalAttempts > 0) rttFailures.toDouble() / totalAttempts.toDouble() else null

        val status = when {
            latencyMs == null && downloadBps == null && hadTimeout -> MeasurementStatus.TIMEOUT
            latencyMs == null && downloadBps == null -> MeasurementStatus.FAILED
            latencyMs == null || downloadBps == null || hadTimeout -> {
                flags += QualityFlag.PARTIAL
                MeasurementStatus.PARTIAL
            }
            else -> {
                if (flags.isEmpty()) flags += QualityFlag.VALID
                MeasurementStatus.COMPLETED
            }
        }

        PerformanceMeasurement(
            measurementId = measurementId,
            sessionId = sessionId,
            testMethodVersion = TEST_METHOD_VERSION,
            endpointId = config.endpointId,
            endpointRegion = config.endpointRegion,
            protocol = "HTTPS",
            startedAtIso = startedAtIso,
            completedAtIso = Instant.now().toString(),
            downloadBps = downloadBps,
            uploadBps = null,
            latencyMs = latencyMs,
            latencySampleCount = rttSamples.size,
            jitterMs = jitterMs,
            jitterMethod = JITTER_METHOD,
            packetLossRatio = lossRatio,
            packetLossMethod = PACKET_LOSS_METHOD,
            dnsDurationMs = dnsDurationMs,
            dnsResolverPath = DNS_RESOLVER_PATH,
            bytesDownloaded = bytesDownloaded,
            bytesUploaded = 0L,
            status = status,
            qualityFlags = flags
        )
    }

    internal fun computeMedian(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        } else {
            sorted[mid]
        }
    }

    internal fun computeConsecutiveJitter(values: List<Double>): Double? {
        if (values.size < 2) return null
        var sum = 0.0
        for (i in 1 until values.size) {
            sum += abs(values[i] - values[i - 1])
        }
        return sum / (values.size - 1)
    }
}
