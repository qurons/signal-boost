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
    val maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
    /** Warm-up discard window excluded from steady-state goodput (`perf-1.0.0` baseline: 1_000 ms). */
    val warmUpMs: Long = DEFAULT_WARM_UP_MS,
    /** Spacing between completed RTT probes to avoid self-queuing burst artifacts. */
    val rttInterProbeDelayMs: Long = DEFAULT_RTT_INTER_PROBE_DELAY_MS,
    /** Pre-test `/health` probe timeout before payload transfer. */
    val healthCheckTimeoutMs: Long = DEFAULT_HEALTH_CHECK_TIMEOUT_MS,
    /** Explicit stream concurrency disclosure (single-stream baseline = 1). */
    val streamConcurrency: Int = DEFAULT_STREAM_CONCURRENCY,
    /**
     * Hard application-payload byte cap across download + upload for one run (`SBA-0006`: 40 MB).
     * Probe overhead (DNS/RTT/health) is excluded from this cap; transfers are truncated to fit.
     */
    val hardByteCapBytes: Long = DEFAULT_HARD_BYTE_CAP_BYTES
) {
    init {
        require(downloadPayloadBytes >= 0L) { "downloadPayloadBytes must be >= 0" }
        require(uploadPayloadBytes >= 0L) { "uploadPayloadBytes must be >= 0" }
        require(rttSampleCount >= 0) { "rttSampleCount must be >= 0" }
        require(rttTimeoutMs > 0L) { "rttTimeoutMs must be > 0" }
        require(dnsProbeHost.isNotBlank()) { "dnsProbeHost must not be blank" }
        require(maxDurationMs > 0L) { "maxDurationMs must be > 0" }
        require(warmUpMs >= 0L) { "warmUpMs must be >= 0" }
        require(rttInterProbeDelayMs >= 0L) { "rttInterProbeDelayMs must be >= 0" }
        require(healthCheckTimeoutMs > 0L) { "healthCheckTimeoutMs must be > 0" }
        require(streamConcurrency >= 1) { "streamConcurrency must be >= 1" }
        require(hardByteCapBytes > 0L) { "hardByteCapBytes must be > 0" }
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
        val probeBytes = (rttSampleCount.toLong() * ESTIMATED_RTT_PROBE_BYTES) +
            ESTIMATED_DNS_PROBE_BYTES +
            ESTIMATED_HEALTH_PROBE_BYTES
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
        const val DEFAULT_WARM_UP_MS: Long = 1_000L
        const val DEFAULT_RTT_INTER_PROBE_DELAY_MS: Long = 150L
        const val DEFAULT_HEALTH_CHECK_TIMEOUT_MS: Long = 1_500L
        const val DEFAULT_STREAM_CONCURRENCY: Int = 1
        const val DEFAULT_HARD_BYTE_CAP_BYTES: Long = MeasurementBudgetTargets.STANDARD_HARD_BYTE_CAP

        internal const val ESTIMATED_RTT_PROBE_BYTES: Long = 1_024L
        internal const val ESTIMATED_DNS_PROBE_BYTES: Long = 512L
        internal const val ESTIMATED_HEALTH_PROBE_BYTES: Long = 512L
        internal const val MAX_OVERHEAD_MULTIPLIER: Double = 1.20

        val DEFAULT: MeasurementConfig = MeasurementConfig()

        val LIGHTWEIGHT: MeasurementConfig = MeasurementConfig(
            downloadPayloadBytes = 2_000_000L,
            uploadPayloadBytes = 1_000_000L,
            rttSampleCount = 6,
            rttTimeoutMs = 2_000L,
            dnsProbeHost = DEFAULT_DNS_PROBE_HOST,
            maxDurationMs = 15_000L,
            warmUpMs = 500L,
            rttInterProbeDelayMs = 100L,
            healthCheckTimeoutMs = 1_000L,
            streamConcurrency = 1,
            hardByteCapBytes = MeasurementBudgetTargets.STANDARD_HARD_BYTE_CAP
        )

        /**
         * Quick Health Check profile: DNS + RTT/jitter only (no throughput payloads).
         * Stays under the `<= 0.25 MB` / `<= 5 s` `SBA-0006` quick-health budget for payload bytes.
         */
        val QUICK_HEALTH: MeasurementConfig = MeasurementConfig(
            downloadPayloadBytes = 0L,
            uploadPayloadBytes = 0L,
            rttSampleCount = 10,
            rttTimeoutMs = 2_000L,
            dnsProbeHost = DEFAULT_DNS_PROBE_HOST,
            maxDurationMs = MeasurementBudgetTargets.QUICK_HEALTH_MAX_DURATION_MS,
            warmUpMs = 0L,
            rttInterProbeDelayMs = 150L,
            healthCheckTimeoutMs = 1_000L,
            streamConcurrency = 1,
            hardByteCapBytes = MeasurementBudgetTargets.QUICK_HEALTH_MAX_BYTES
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
