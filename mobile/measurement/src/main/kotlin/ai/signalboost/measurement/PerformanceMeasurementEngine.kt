package ai.signalboost.measurement

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.time.Instant
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Result of a non-personal DNS resolution timing probe (SignalDoc/11_MEASUREMENT_METHODOLOGY.md Sec 7).
 */
data class DnsProbeResult(
    val success: Boolean,
    val durationMs: Double? = null,
    val resolverPath: String? = null,
    val timedOut: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Result of a single round-trip time (RTT) sample probe to a controlled endpoint.
 */
data class RttSampleResult(
    val success: Boolean,
    val rttMs: Double? = null,
    val timedOut: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Result of a bounded application-layer download or upload transfer.
 */
data class TransferResult(
    val success: Boolean,
    val bytesTransferred: Long = 0L,
    val durationMs: Long = 0L,
    val timedOut: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Lifecycle stage reported to callers during active measurements.
 */
enum class MeasurementStage {
    DNS,
    RTT,
    DOWNLOAD,
    UPLOAD,
    COMPLETED,
    CANCELLED,
    FAILED
}

/**
 * Progress snapshot emitted during [PerformanceMeasurementEngine.runMeasurement].
 */
data class MeasurementProgress(
    val stage: MeasurementStage,
    val fraction: Float
)

/**
 * Pluggable network probe transport for active measurements.
 * Implementations MUST respect cooperative coroutine cancellation and never log user PII.
 */
interface NetworkProbeTransport {
    suspend fun measureDnsMillis(host: String): DnsProbeResult

    suspend fun measureRttMillis(endpoint: MeasurementEndpoint, timeoutMs: Long): RttSampleResult

    suspend fun measureDownload(
        endpoint: MeasurementEndpoint,
        targetBytes: Long,
        onProgress: (Float) -> Unit = {}
    ): TransferResult

    suspend fun measureUpload(
        endpoint: MeasurementEndpoint,
        targetBytes: Long,
        onProgress: (Float) -> Unit = {}
    ): TransferResult
}

/**
 * Supplies the active OS network transport so mid-test handovers (e.g. WIFI -> CELLULAR)
 * are flagged as [QualityFlag.TRANSPORT_CHANGED].
 */
fun interface ActiveTransportProvider {
    fun currentTransport(): NetworkTransport
}

/**
 * Production JVM HTTP/DNS implementation of [NetworkProbeTransport].
 *
 * Uses [InetAddress.getByName] for a configured non-personal probe host and [HttpURLConnection]
 * with strict connect/read timeouts and cooperative coroutine cancellation (`ensureActive()`).
 */
class JvmHttpProbeTransport(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES
) : NetworkProbeTransport {

    init {
        require(connectTimeoutMs > 0) { "connectTimeoutMs must be > 0" }
        require(readTimeoutMs > 0) { "readTimeoutMs must be > 0" }
        require(chunkSizeBytes > 0) { "chunkSizeBytes must be > 0" }
    }

    override suspend fun measureDnsMillis(host: String): DnsProbeResult = withContext(dispatcher) {
        currentCoroutineContext().ensureActive()
        val sanitizedHost = host.trim()
        if (sanitizedHost.isEmpty() || !SAFE_PROBE_HOST_REGEX.matches(sanitizedHost)) {
            return@withContext DnsProbeResult(
                success = false,
                errorMessage = "Invalid non-personal DNS probe host"
            )
        }

        val startNanos = System.nanoTime()
        try {
            InetAddress.getByName(sanitizedHost)
            currentCoroutineContext().ensureActive()
            val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000.0
            DnsProbeResult(
                success = true,
                durationMs = elapsedMs,
                resolverPath = "system-dns"
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: SocketTimeoutException) {
            DnsProbeResult(
                success = false,
                timedOut = true,
                resolverPath = "system-dns",
                errorMessage = e.message ?: "DNS lookup timed out"
            )
        } catch (e: UnknownHostException) {
            DnsProbeResult(
                success = false,
                resolverPath = "system-dns",
                errorMessage = e.message ?: "DNS host resolution failed"
            )
        } catch (e: IOException) {
            DnsProbeResult(
                success = false,
                resolverPath = "system-dns",
                errorMessage = e.message ?: "DNS probe I/O error"
            )
        }
    }

    override suspend fun measureRttMillis(
        endpoint: MeasurementEndpoint,
        timeoutMs: Long
    ): RttSampleResult = withContext(dispatcher) {
        currentCoroutineContext().ensureActive()
        val boundedTimeout = timeoutMs.coerceIn(100L, Int.MAX_VALUE.toLong()).toInt()
        var connection: HttpURLConnection? = null
        try {
            val url = URI.create(endpoint.rttUrl()).toURL()
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = boundedTimeout
                readTimeout = boundedTimeout
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Cache-Control", "no-store")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val startNanos = System.nanoTime()
            connection.connect()
            val responseCode = connection.responseCode
            val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000.0
            currentCoroutineContext().ensureActive()

            if (responseCode in 200..399) {
                RttSampleResult(success = true, rttMs = elapsedMs)
            } else {
                RttSampleResult(success = false, errorMessage = "Unexpected HTTP status $responseCode")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: SocketTimeoutException) {
            RttSampleResult(
                success = false,
                timedOut = true,
                errorMessage = e.message ?: "RTT probe timed out"
            )
        } catch (e: IOException) {
            RttSampleResult(
                success = false,
                errorMessage = e.message ?: "RTT probe I/O error"
            )
        } finally {
            connection?.disconnect()
        }
    }

    override suspend fun measureDownload(
        endpoint: MeasurementEndpoint,
        targetBytes: Long,
        onProgress: (Float) -> Unit
    ): TransferResult = withContext(dispatcher) {
        currentCoroutineContext().ensureActive()
        if (targetBytes <= 0L) {
            onProgress(1f)
            return@withContext TransferResult(success = true, bytesTransferred = 0L, durationMs = 0L)
        }

        var connection: HttpURLConnection? = null
        var totalBytesRead = 0L
        var startNanos = 0L
        try {
            val url = URI.create(endpoint.downloadUrl(targetBytes)).toURL()
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Cache-Control", "no-store")
                setRequestProperty("User-Agent", USER_AGENT)
            }

            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                return@withContext TransferResult(
                    success = false,
                    errorMessage = "Download probe returned HTTP $responseCode"
                )
            }

            val buffer = ByteArray(chunkSizeBytes)
            startNanos = System.nanoTime()
            connection.inputStream.use { input ->
                while (totalBytesRead < targetBytes) {
                    currentCoroutineContext().ensureActive()
                    val remaining = (targetBytes - totalBytesRead).coerceAtMost(buffer.size.toLong()).toInt()
                    val read = input.read(buffer, 0, remaining)
                    if (read == -1) break
                    totalBytesRead += read
                    onProgress((totalBytesRead.toFloat() / targetBytes.toFloat()).coerceIn(0f, 1f))
                }
            }
            val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).let { ms ->
                if (totalBytesRead > 0L && ms <= 0L) 1L else ms
            }
            if (totalBytesRead > 0L) {
                TransferResult(
                    success = true,
                    bytesTransferred = totalBytesRead,
                    durationMs = elapsedMs
                )
            } else {
                TransferResult(
                    success = false,
                    bytesTransferred = 0L,
                    durationMs = elapsedMs,
                    errorMessage = "Download stream returned 0 bytes"
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: SocketTimeoutException) {
            val elapsedMs = if (startNanos > 0L) (System.nanoTime() - startNanos) / 1_000_000L else 0L
            TransferResult(
                success = false,
                bytesTransferred = totalBytesRead,
                durationMs = elapsedMs,
                timedOut = true,
                errorMessage = e.message ?: "Download probe timed out"
            )
        } catch (e: IOException) {
            val elapsedMs = if (startNanos > 0L) (System.nanoTime() - startNanos) / 1_000_000L else 0L
            TransferResult(
                success = false,
                bytesTransferred = totalBytesRead,
                durationMs = elapsedMs,
                errorMessage = e.message ?: "Download probe I/O error"
            )
        } finally {
            connection?.disconnect()
        }
    }

    override suspend fun measureUpload(
        endpoint: MeasurementEndpoint,
        targetBytes: Long,
        onProgress: (Float) -> Unit
    ): TransferResult = withContext(dispatcher) {
        currentCoroutineContext().ensureActive()
        if (targetBytes <= 0L) {
            onProgress(1f)
            return@withContext TransferResult(success = true, bytesTransferred = 0L, durationMs = 0L)
        }

        var connection: HttpURLConnection? = null
        var totalBytesWritten = 0L
        var startNanos = 0L
        try {
            val url = URI.create(endpoint.uploadUrl()).toURL()
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                instanceFollowRedirects = false
                setFixedLengthStreamingMode(targetBytes)
                setRequestProperty("Content-Type", "application/octet-stream")
                setRequestProperty("Cache-Control", "no-store")
                setRequestProperty("User-Agent", USER_AGENT)
            }

            // Deterministic non-sensitive payload bytes
            val chunk = ByteArray(chunkSizeBytes) { 0x5A }
            startNanos = System.nanoTime()
            connection.outputStream.use { output ->
                while (totalBytesWritten < targetBytes) {
                    currentCoroutineContext().ensureActive()
                    val toWrite = (targetBytes - totalBytesWritten).coerceAtMost(chunk.size.toLong()).toInt()
                    output.write(chunk, 0, toWrite)
                    totalBytesWritten += toWrite
                    onProgress((totalBytesWritten.toFloat() / targetBytes.toFloat()).coerceIn(0f, 1f))
                }
                output.flush()
            }

            val responseCode = connection.responseCode
            val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).let { ms ->
                if (totalBytesWritten > 0L && ms <= 0L) 1L else ms
            }
            if (responseCode in 200..299) {
                TransferResult(
                    success = true,
                    bytesTransferred = totalBytesWritten,
                    durationMs = elapsedMs
                )
            } else {
                TransferResult(
                    success = false,
                    bytesTransferred = totalBytesWritten,
                    durationMs = elapsedMs,
                    errorMessage = "Upload probe returned HTTP $responseCode"
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: SocketTimeoutException) {
            val elapsedMs = if (startNanos > 0L) (System.nanoTime() - startNanos) / 1_000_000L else 0L
            TransferResult(
                success = false,
                bytesTransferred = totalBytesWritten,
                durationMs = elapsedMs,
                timedOut = true,
                errorMessage = e.message ?: "Upload probe timed out"
            )
        } catch (e: IOException) {
            val elapsedMs = if (startNanos > 0L) (System.nanoTime() - startNanos) / 1_000_000L else 0L
            TransferResult(
                success = false,
                bytesTransferred = totalBytesWritten,
                durationMs = elapsedMs,
                errorMessage = e.message ?: "Upload probe I/O error"
            )
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS: Int = 5_000
        const val DEFAULT_READ_TIMEOUT_MS: Int = 10_000
        const val DEFAULT_CHUNK_SIZE_BYTES: Int = 16 * 1024
        private const val USER_AGENT: String = "SignalBoost-Measurement/perf-1.0.0"
        private val SAFE_PROBE_HOST_REGEX = Regex("^[A-Za-z0-9.-]{1,253}$")
    }
}

/**
 * Repeatable, transparent active performance measurement engine (`perf-1.0.0`).
 *
 * Implements SignalDoc/11_MEASUREMENT_METHODOLOGY.md:
 * - Application-level goodput: `(bytes * 8.0 / durationSeconds).toLong()`
 * - Median RTT and `CONSECUTIVE_ABS_DIFF_MEAN` jitter (`mean(|rtt_i - rtt_{i-1}|)`)
 * - Honest quality flagging (`LOW_SAMPLE_COUNT`, `ENDPOINT_UNHEALTHY`, `TRANSPORT_CHANGED`,
 *   `TIMEOUT`, `PARTIAL`, `CANCELLED`, `VALID`)
 * - Cooperative cancellation producing `MeasurementStatus.CANCELLED` + `QualityFlag.CANCELLED` (FR-PERF-008)
 * - Never substitutes missing/failed metrics with 0.
 */
class PerformanceMeasurementEngine(
    private val transport: NetworkProbeTransport = JvmHttpProbeTransport(),
    private val activeTransportProvider: ActiveTransportProvider = ActiveTransportProvider { NetworkTransport.UNKNOWN },
    private val clock: () -> Instant = { Instant.now() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    /**
     * Executes DNS, RTT/jitter, download goodput, and upload goodput probes against [endpoint]
     * under the bounded [config], returning a canonical [PerformanceMeasurement].
     */
    suspend fun runMeasurement(
        sessionId: String,
        endpoint: MeasurementEndpoint,
        config: MeasurementConfig = MeasurementConfig.DEFAULT,
        measurementId: String = idGenerator(),
        onProgress: (MeasurementProgress) -> Unit = {}
    ): PerformanceMeasurement {
        val startedAtIso = clock().toString()
        val initialTransport = activeTransportProvider.currentTransport()
        val qualityFlags = mutableSetOf<QualityFlag>()

        // Fail fast if the endpoint is known unhealthy before probing
        if (!endpoint.healthy) {
            onProgress(MeasurementProgress(MeasurementStage.FAILED, 1f))
            return PerformanceMeasurement(
                measurementId = measurementId,
                sessionId = sessionId,
                testMethodVersion = TEST_METHOD_VERSION,
                endpointId = endpoint.endpointId,
                endpointRegion = endpoint.region,
                protocol = endpoint.protocol,
                startedAtIso = startedAtIso,
                completedAtIso = clock().toString(),
                status = MeasurementStatus.FAILED,
                qualityFlags = setOf(QualityFlag.ENDPOINT_UNHEALTHY)
            )
        }

        val deadlineNanos = System.nanoTime() + config.maxDurationMs * 1_000_000L
        var budgetExceeded = false
        var transportChanged = false

        var dnsDurationMs: Double? = null
        var dnsResolverPath: String? = null
        var dnsFailed = false

        val rttSamples = mutableListOf<Double>()
        var downloadBps: Long? = null
        var uploadBps: Long? = null
        var bytesDownloaded = 0L
        var bytesUploaded = 0L

        fun checkTransportChange() {
            val currentTransport = activeTransportProvider.currentTransport()
            if (initialTransport != NetworkTransport.UNKNOWN &&
                currentTransport != NetworkTransport.UNKNOWN &&
                currentTransport != initialTransport
            ) {
                transportChanged = true
                qualityFlags += QualityFlag.TRANSPORT_CHANGED
            }
        }

        fun hasRemainingBudget(): Boolean {
            val remaining = System.nanoTime() < deadlineNanos
            if (!remaining) {
                budgetExceeded = true
                qualityFlags += QualityFlag.TIMEOUT
            }
            return remaining
        }

        try {
            currentCoroutineContext().ensureActive()

            // Stage 1: DNS resolution timing (non-personal probe host only)
            onProgress(MeasurementProgress(MeasurementStage.DNS, 0.05f))
            val dnsResult = transport.measureDnsMillis(config.dnsProbeHost)
            dnsResolverPath = dnsResult.resolverPath
            if (dnsResult.success && dnsResult.durationMs != null) {
                dnsDurationMs = dnsResult.durationMs
            } else {
                dnsFailed = true
                if (dnsResult.timedOut) {
                    qualityFlags += QualityFlag.TIMEOUT
                }
            }
            checkTransportChange()

            // Stage 2: RTT probe sequence for median RTT & CONSECUTIVE_ABS_DIFF_MEAN jitter
            for (index in 0 until config.rttSampleCount) {
                currentCoroutineContext().ensureActive()
                if (!hasRemainingBudget()) break

                val sample = transport.measureRttMillis(endpoint, config.rttTimeoutMs)
                if (sample.success && sample.rttMs != null) {
                    rttSamples += sample.rttMs
                } else if (sample.timedOut) {
                    qualityFlags += QualityFlag.TIMEOUT
                }
                val rttFrac = 0.05f + 0.25f * ((index + 1).toFloat() / config.rttSampleCount.toFloat())
                onProgress(MeasurementProgress(MeasurementStage.RTT, rttFrac))
            }
            checkTransportChange()

            // Stage 3: Bounded download goodput
            if (config.downloadPayloadBytes > 0L && hasRemainingBudget()) {
                currentCoroutineContext().ensureActive()
                onProgress(MeasurementProgress(MeasurementStage.DOWNLOAD, 0.30f))
                val downloadResult = transport.measureDownload(
                    endpoint = endpoint,
                    targetBytes = config.downloadPayloadBytes
                ) { dlFrac ->
                    onProgress(MeasurementProgress(MeasurementStage.DOWNLOAD, 0.30f + 0.35f * dlFrac))
                }
                bytesDownloaded = downloadResult.bytesTransferred.coerceAtLeast(0L)
                if (downloadResult.success && downloadResult.bytesTransferred > 0L && downloadResult.durationMs > 0L) {
                    downloadBps = computeGoodputBps(downloadResult.bytesTransferred, downloadResult.durationMs)
                } else if (downloadResult.timedOut) {
                    qualityFlags += QualityFlag.TIMEOUT
                }
            }
            checkTransportChange()

            // Stage 4: Bounded upload goodput
            if (config.uploadPayloadBytes > 0L && hasRemainingBudget()) {
                currentCoroutineContext().ensureActive()
                onProgress(MeasurementProgress(MeasurementStage.UPLOAD, 0.65f))
                val uploadResult = transport.measureUpload(
                    endpoint = endpoint,
                    targetBytes = config.uploadPayloadBytes
                ) { ulFrac ->
                    onProgress(MeasurementProgress(MeasurementStage.UPLOAD, 0.65f + 0.35f * ulFrac))
                }
                bytesUploaded = uploadResult.bytesTransferred.coerceAtLeast(0L)
                if (uploadResult.success && uploadResult.bytesTransferred > 0L && uploadResult.durationMs > 0L) {
                    uploadBps = computeGoodputBps(uploadResult.bytesTransferred, uploadResult.durationMs)
                } else if (uploadResult.timedOut) {
                    qualityFlags += QualityFlag.TIMEOUT
                }
            }
            checkTransportChange()
        } catch (_: CancellationException) {
            onProgress(MeasurementProgress(MeasurementStage.CANCELLED, 1f))
            val latencyMs = computeMedian(rttSamples)
            val jitterMs = computeConsecutiveAbsDiffMean(rttSamples)
            val cancelledFlags = (qualityFlags + QualityFlag.CANCELLED) - QualityFlag.VALID
            return PerformanceMeasurement(
                measurementId = measurementId,
                sessionId = sessionId,
                testMethodVersion = TEST_METHOD_VERSION,
                endpointId = endpoint.endpointId,
                endpointRegion = endpoint.region,
                protocol = endpoint.protocol,
                startedAtIso = startedAtIso,
                completedAtIso = clock().toString(),
                downloadBps = downloadBps,
                uploadBps = uploadBps,
                latencyMs = latencyMs,
                latencySampleCount = rttSamples.size,
                jitterMs = jitterMs,
                jitterMethod = if (jitterMs != null) JITTER_METHOD_CONSECUTIVE_ABS_DIFF_MEAN else null,
                packetLossRatio = null,
                packetLossMethod = null,
                dnsDurationMs = dnsDurationMs,
                dnsResolverPath = dnsResolverPath,
                bytesDownloaded = bytesDownloaded,
                bytesUploaded = bytesUploaded,
                status = MeasurementStatus.CANCELLED,
                qualityFlags = cancelledFlags
            )
        }

        val latencyMs = computeMedian(rttSamples)
        val jitterMs = computeConsecutiveAbsDiffMean(rttSamples)
        val jitterMethod = if (jitterMs != null) JITTER_METHOD_CONSECUTIVE_ABS_DIFF_MEAN else null

        if (config.rttSampleCount > 0 && rttSamples.size < MIN_RECOMMENDED_RTT_SAMPLES) {
            qualityFlags += QualityFlag.LOW_SAMPLE_COUNT
        }

        val endpointStagesConfigured = listOf(
            config.rttSampleCount > 0,
            config.downloadPayloadBytes > 0L,
            config.uploadPayloadBytes > 0L
        ).count { it }

        val endpointStagesSucceeded = listOf(
            config.rttSampleCount > 0 && rttSamples.isNotEmpty(),
            config.downloadPayloadBytes > 0L && downloadBps != null,
            config.uploadPayloadBytes > 0L && uploadBps != null
        ).count { it }

        val allEndpointProbesFailed = endpointStagesConfigured > 0 && endpointStagesSucceeded == 0

        val status = when {
            allEndpointProbesFailed -> {
                qualityFlags += QualityFlag.ENDPOINT_UNHEALTHY
                qualityFlags.remove(QualityFlag.VALID)
                onProgress(MeasurementProgress(MeasurementStage.FAILED, 1f))
                MeasurementStatus.FAILED
            }
            transportChanged -> {
                qualityFlags += QualityFlag.TRANSPORT_CHANGED
                qualityFlags += QualityFlag.PARTIAL
                qualityFlags.remove(QualityFlag.VALID)
                onProgress(MeasurementProgress(MeasurementStage.COMPLETED, 1f))
                MeasurementStatus.PARTIAL
            }
            endpointStagesSucceeded < endpointStagesConfigured || dnsFailed || budgetExceeded -> {
                qualityFlags += QualityFlag.PARTIAL
                qualityFlags.remove(QualityFlag.VALID)
                onProgress(MeasurementProgress(MeasurementStage.COMPLETED, 1f))
                MeasurementStatus.PARTIAL
            }
            else -> {
                if (QualityFlag.LOW_SAMPLE_COUNT !in qualityFlags && QualityFlag.TIMEOUT !in qualityFlags) {
                    qualityFlags += QualityFlag.VALID
                }
                onProgress(MeasurementProgress(MeasurementStage.COMPLETED, 1f))
                MeasurementStatus.COMPLETED
            }
        }

        return PerformanceMeasurement(
            measurementId = measurementId,
            sessionId = sessionId,
            testMethodVersion = TEST_METHOD_VERSION,
            endpointId = endpoint.endpointId,
            endpointRegion = endpoint.region,
            protocol = endpoint.protocol,
            startedAtIso = startedAtIso,
            completedAtIso = clock().toString(),
            downloadBps = downloadBps,
            uploadBps = uploadBps,
            latencyMs = latencyMs,
            latencySampleCount = rttSamples.size,
            jitterMs = jitterMs,
            jitterMethod = jitterMethod,
            // Packet loss requires an explicit packet-based probe (11_MEASUREMENT_METHODOLOGY.md Sec 6).
            packetLossRatio = null,
            packetLossMethod = null,
            dnsDurationMs = dnsDurationMs,
            dnsResolverPath = dnsResolverPath,
            bytesDownloaded = bytesDownloaded,
            bytesUploaded = bytesUploaded,
            status = status,
            qualityFlags = qualityFlags.toSet()
        )
    }

    /**
     * Helper to construct a clean cancelled [PerformanceMeasurement] when a caller cancels
     * an outer coroutine job externally (FR-PERF-008).
     */
    fun buildCancelledMeasurement(
        sessionId: String,
        endpoint: MeasurementEndpoint,
        startedAtIso: String,
        measurementId: String = idGenerator(),
        bytesDownloaded: Long = 0L,
        bytesUploaded: Long = 0L,
        additionalFlags: Set<QualityFlag> = emptySet()
    ): PerformanceMeasurement = PerformanceMeasurement(
        measurementId = measurementId,
        sessionId = sessionId,
        testMethodVersion = TEST_METHOD_VERSION,
        endpointId = endpoint.endpointId,
        endpointRegion = endpoint.region,
        protocol = endpoint.protocol,
        startedAtIso = startedAtIso,
        completedAtIso = clock().toString(),
        bytesDownloaded = bytesDownloaded.coerceAtLeast(0L),
        bytesUploaded = bytesUploaded.coerceAtLeast(0L),
        status = MeasurementStatus.CANCELLED,
        qualityFlags = (additionalFlags + QualityFlag.CANCELLED) - QualityFlag.VALID
    )

    companion object {
        const val TEST_METHOD_VERSION: String = "perf-1.0.0"
        const val JITTER_METHOD_CONSECUTIVE_ABS_DIFF_MEAN: String = "CONSECUTIVE_ABS_DIFF_MEAN"
        const val MIN_RECOMMENDED_RTT_SAMPLES: Int = 5

        /**
         * Application-level goodput in bits per second:
         * `goodput_bps = (bytes * 8.0 / durationSeconds).toLong()`.
         */
        fun computeGoodputBps(bytesTransferred: Long, durationMs: Long): Long? {
            if (bytesTransferred <= 0L || durationMs <= 0L) return null
            val durationSeconds = durationMs / 1000.0
            return (bytesTransferred * 8.0 / durationSeconds).toLong()
        }

        /**
         * Computes exact sample median (null when empty; never fabricates 0.0).
         */
        fun computeMedian(samples: List<Double>): Double? {
            if (samples.isEmpty()) return null
            val sorted = samples.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) {
                sorted[mid]
            } else {
                (sorted[mid - 1] + sorted[mid]) / 2.0
            }
        }

        /**
         * Computes `CONSECUTIVE_ABS_DIFF_MEAN` jitter: `mean(|rtt_i - rtt_{i-1}|)` in original
         * chronological sample order (SignalDoc/11_MEASUREMENT_METHODOLOGY.md Sec 5).
         * Returns null when fewer than 2 samples are available.
         */
        fun computeConsecutiveAbsDiffMean(samples: List<Double>): Double? {
            if (samples.size < 2) return null
            var sumAbsDiff = 0.0
            for (i in 1 until samples.size) {
                sumAbsDiff += abs(samples[i] - samples[i - 1])
            }
            return sumAbsDiff / (samples.size - 1)
        }
    }
}
