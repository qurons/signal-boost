package ai.signalboost.measurement

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import kotlinx.serialization.Serializable

/**
 * Distribution summary for a single numeric metric across a repeatability batch
 * (`docs/phase0/MEASUREMENT_PROTOTYPE_PLAN.md` Sec 9).
 */
@Serializable
data class MetricDistributionSummary(
    val sampleCount: Int,
    val min: Double,
    val p25: Double,
    val median: Double,
    val p75: Double,
    val iqr: Double,
    val max: Double,
    val relativeSpread: Double?
)

/**
 * Aggregated repeatability and data-budget summary for a batch of [PerformanceMeasurement] runs.
 */
@Serializable
data class RepeatabilityBatchSummary(
    val batchId: String,
    val endpointId: String,
    val endpointRegion: String,
    val testMethodVersion: String,
    val totalRuns: Int,
    val completedRuns: Int,
    val validRuns: Int,
    val downloadMbps: MetricDistributionSummary? = null,
    val uploadMbps: MetricDistributionSummary? = null,
    val latencyMs: MetricDistributionSummary? = null,
    val jitterMs: MetricDistributionSummary? = null,
    val dnsDurationMs: MetricDistributionSummary? = null,
    val totalBytesTransferred: Long,
    val maxSingleRunBytes: Long,
    val flagCounts: Map<QualityFlag, Int> = emptyMap(),
    val statusCounts: Map<MeasurementStatus, Int> = emptyMap()
)

/**
 * Median delta between a primary and secondary endpoint batch (`secondary - primary`).
 */
@Serializable
data class MetricBiasDelta(
    val primaryMedian: Double,
    val secondaryMedian: Double,
    val absoluteDelta: Double,
    val relativeDeltaPct: Double?
)

/**
 * Cross-endpoint bias comparison for `SBA-0005` (`RETEST_SECOND_ENDPOINT` validation).
 */
@Serializable
data class EndpointBiasComparison(
    val primaryBatchId: String,
    val secondaryBatchId: String,
    val primaryEndpointId: String,
    val secondaryEndpointId: String,
    val downloadMbpsDelta: MetricBiasDelta? = null,
    val uploadMbpsDelta: MetricBiasDelta? = null,
    val latencyMsDelta: MetricBiasDelta? = null,
    val jitterMsDelta: MetricBiasDelta? = null,
    val dnsDurationMsDelta: MetricBiasDelta? = null
)

/**
 * Computes repeatability stability (median, IQR, min/max, relative spread) and
 * cross-endpoint bias deltas per `docs/phase0/MEASUREMENT_PROTOTYPE_PLAN.md` Sec 9.
 */
object RepeatabilityAnalyzer {

    private const val BITS_PER_MEGABIT: Double = 1_000_000.0

    fun summarizeMetric(values: List<Double>): MetricDistributionSummary? {
        val valid = values.filter { it.isFinite() }.sorted()
        if (valid.isEmpty()) return null

        val p25 = percentile(valid, 0.25)
        val median = percentile(valid, 0.50)
        val p75 = percentile(valid, 0.75)
        val iqr = (p75 - p25).coerceAtLeast(0.0)
        val relativeSpread = if (median > 0.0) iqr / median else null

        return MetricDistributionSummary(
            sampleCount = valid.size,
            min = valid.first(),
            p25 = p25,
            median = median,
            p75 = p75,
            iqr = iqr,
            max = valid.last(),
            relativeSpread = relativeSpread
        )
    }

    fun summarizeBatch(
        batchId: String,
        measurements: List<PerformanceMeasurement>
    ): RepeatabilityBatchSummary {
        require(batchId.isNotBlank()) { "batchId must not be blank" }
        require(measurements.isNotEmpty()) { "measurements must not be empty" }

        val first = measurements.first()
        val flagCounts = linkedMapOf<QualityFlag, Int>()
        val statusCounts = linkedMapOf<MeasurementStatus, Int>()

        var completedRuns = 0
        var validRuns = 0
        var totalBytes = 0L
        var maxSingleRunBytes = 0L

        for (m in measurements) {
            statusCounts[m.status] = (statusCounts[m.status] ?: 0) + 1
            if (m.status == MeasurementStatus.COMPLETED) completedRuns++
            if (QualityFlag.VALID in m.qualityFlags) validRuns++
            for (flag in m.qualityFlags) {
                flagCounts[flag] = (flagCounts[flag] ?: 0) + 1
            }
            val runBytes = m.bytesDownloaded + m.bytesUploaded
            totalBytes += runBytes
            if (runBytes > maxSingleRunBytes) {
                maxSingleRunBytes = runBytes
            }
        }

        return RepeatabilityBatchSummary(
            batchId = batchId,
            endpointId = first.endpointId,
            endpointRegion = first.endpointRegion,
            testMethodVersion = first.testMethodVersion,
            totalRuns = measurements.size,
            completedRuns = completedRuns,
            validRuns = validRuns,
            downloadMbps = summarizeMetric(measurements.mapNotNull { it.downloadBps?.let { bps -> bps / BITS_PER_MEGABIT } }),
            uploadMbps = summarizeMetric(measurements.mapNotNull { it.uploadBps?.let { bps -> bps / BITS_PER_MEGABIT } }),
            latencyMs = summarizeMetric(measurements.mapNotNull { it.latencyMs }),
            jitterMs = summarizeMetric(measurements.mapNotNull { it.jitterMs }),
            dnsDurationMs = summarizeMetric(measurements.mapNotNull { it.dnsDurationMs }),
            totalBytesTransferred = totalBytes,
            maxSingleRunBytes = maxSingleRunBytes,
            flagCounts = flagCounts,
            statusCounts = statusCounts
        )
    }

    fun compareEndpoints(
        primary: RepeatabilityBatchSummary,
        secondary: RepeatabilityBatchSummary
    ): EndpointBiasComparison = EndpointBiasComparison(
        primaryBatchId = primary.batchId,
        secondaryBatchId = secondary.batchId,
        primaryEndpointId = primary.endpointId,
        secondaryEndpointId = secondary.endpointId,
        downloadMbpsDelta = deltaOrNull(primary.downloadMbps, secondary.downloadMbps),
        uploadMbpsDelta = deltaOrNull(primary.uploadMbps, secondary.uploadMbps),
        latencyMsDelta = deltaOrNull(primary.latencyMs, secondary.latencyMs),
        jitterMsDelta = deltaOrNull(primary.jitterMs, secondary.jitterMs),
        dnsDurationMsDelta = deltaOrNull(primary.dnsDurationMs, secondary.dnsDurationMs)
    )

    private fun deltaOrNull(
        primary: MetricDistributionSummary?,
        secondary: MetricDistributionSummary?
    ): MetricBiasDelta? {
        if (primary == null || secondary == null) return null
        val absDelta = secondary.median - primary.median
        val relPct = if (primary.median > 0.0) (absDelta / primary.median) * 100.0 else null
        return MetricBiasDelta(
            primaryMedian = primary.median,
            secondaryMedian = secondary.median,
            absoluteDelta = absDelta,
            relativeDeltaPct = relPct
        )
    }

    private fun percentile(sorted: List<Double>, q: Double): Double {
        if (sorted.size == 1) return sorted.first()
        val pos = q * (sorted.size - 1)
        val lower = pos.toInt()
        val upper = (lower + 1).coerceAtMost(sorted.lastIndex)
        val fraction = pos - lower
        return sorted[lower] + fraction * (sorted[upper] - sorted[lower])
    }
}
