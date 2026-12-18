package ai.signalboost.measurement

import kotlinx.serialization.Serializable

/**
 * Bounded active-measurement configuration (FR-PERF-007, SignalDoc/11_MEASUREMENT_METHODOLOGY.md Sec 3, 7, 13).
 *
 * Uses short bounded transfers and a strictly non-personal DNS probe host (never user browsing history).
 */
@Serializable
data class MeasurementConfig(
    val downloadPayloadBytes: Long = DEFAULT_DOWNLOAD_PAYLOAD_BYTES,
    val uploadPayloadBytes: Long = DEFAULT_UPLOAD_PAYLOAD_BYTES,
    val rttSampleCount: Int = DEFAULT_RTT_SAMPLE_COUNT,
    val rttTimeoutMs: Long = DEFAULT_RTT_TIMEOUT_MS,
    val dnsProbeHost: String = DEFAULT_DNS_PROBE_HOST,
    val maxDurationMs: Long = DEFAULT_MAX_DURATION_MS
) {
    init {
        require(downloadPayloadBytes >= 0L) { "downloadPayloadBytes must be >= 0" }
        require(uploadPayloadBytes >= 0L) { "uploadPayloadBytes must be >= 0" }
        require(rttSampleCount >= 0) { "rttSampleCount must be >= 0" }
        require(rttTimeoutMs > 0L) { "rttTimeoutMs must be > 0" }
        require(dnsProbeHost.isNotBlank()) { "dnsProbeHost must not be blank" }
        require(maxDurationMs > 0L) { "maxDurationMs must be > 0" }
    }

    /**
     * Returns an honest pre-test data usage range in decimal megabytes (MB, 1 MB = 1,000,000 bytes)
     * BEFORE running active probes (FR-PERF-007).
     *
     * - Lower bound (`start`): configured application download + upload payload plus minimal DNS/RTT probe bytes.
     * - Upper bound (`endInclusive`): adds conservative protocol framing (TCP/IP/TLS/HTTP) and retransmission headroom (+20%).
     */
    fun estimateDataUsageRangeMb(): ClosedFloatingPointRange<Double> {
        val payloadBytes = downloadPayloadBytes + uploadPayloadBytes
        val probeBytes = (rttSampleCount.toLong() * ESTIMATED_RTT_PROBE_BYTES) + ESTIMATED_DNS_PROBE_BYTES
        val minBytes = payloadBytes + probeBytes
        val minMb = minBytes / BYTES_PER_MEGABYTE
        val maxMb = (minBytes * MAX_OVERHEAD_MULTIPLIER) / BYTES_PER_MEGABYTE
        return minMb..maxMb
    }

    companion object {
        const val BYTES_PER_MEGABYTE: Double = 1_000_000.0
        const val DEFAULT_DOWNLOAD_PAYLOAD_BYTES: Long = 5_000_000L
        const val DEFAULT_UPLOAD_PAYLOAD_BYTES: Long = 2_000_000L
        const val DEFAULT_RTT_SAMPLE_COUNT: Int = 10
        const val DEFAULT_RTT_TIMEOUT_MS: Long = 2_500L
        const val DEFAULT_DNS_PROBE_HOST: String = "probe.signalboost.ai"
        const val DEFAULT_MAX_DURATION_MS: Long = 20_000L

        internal const val ESTIMATED_RTT_PROBE_BYTES: Long = 1_024L
        internal const val ESTIMATED_DNS_PROBE_BYTES: Long = 512L
        internal const val MAX_OVERHEAD_MULTIPLIER: Double = 1.20

        val DEFAULT: MeasurementConfig = MeasurementConfig()

        val LIGHTWEIGHT: MeasurementConfig = MeasurementConfig(
            downloadPayloadBytes = 2_000_000L,
            uploadPayloadBytes = 1_000_000L,
            rttSampleCount = 6,
            rttTimeoutMs = 2_000L,
            dnsProbeHost = DEFAULT_DNS_PROBE_HOST,
            maxDurationMs = 15_000L
        )
    }
}

/**
 * Immutable pre-test plan pairing the selected [endpoint], bounded [config], and pre-test
 * [estimatedDataUsageMb] disclosure (FR-PERF-007).
 */
data class MeasurementPlan(
    val endpoint: MeasurementEndpoint,
    val config: MeasurementConfig = MeasurementConfig.DEFAULT
) {
    val estimatedDataUsageMb: ClosedFloatingPointRange<Double>
        get() = config.estimateDataUsageRangeMb()
}
