package ai.signalboost.measurement

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import java.util.Locale
import kotlin.math.abs

/**
 * Descriptive spread statistics for one numeric metric across a repeatability batch
 * (`docs/phase0/MEASUREMENT_PROTOTYPE_PLAN.md` Sec 9 step 7).
 *
 * - [median] — robust central tendency
 * - [iqr] — `p75 - p25`
 * - [relativeSpread] — `IQR / median` when median is finite and non-zero; otherwise null
 *
 * Missing/null run values are excluded (never substituted with `0.0`).
 */
data class MetricSpread(
    val sampleCount: Int,
    val median: Double? = null,
    val iqr: Double? = null,
    val min: Double? = null,
    val max: Double? = null,
    val relativeSpread: Double? = null,
    val p25: Double? = null,
    val p75: Double? = null
) {
    companion object {
        fun fromValues(values: List<Double>): MetricSpread {
            if (values.isEmpty()) {
                return MetricSpread(sampleCount = 0)
            }
            val sorted = values.sorted()
            val median = PerformanceMeasurementEngine.computeMedian(sorted)
            val p25 = LatencyDistribution.computePercentile(sorted, 0.25)
            val p75 = LatencyDistribution.computePercentile(sorted, 0.75)
            val iqr = if (p25 != null && p75 != null) p75 - p25 else null
            val relativeSpread = when {
                median == null || median == 0.0 || iqr == null -> null
                else -> iqr / median
            }
            return MetricSpread(
                sampleCount = sorted.size,
                median = median,
                iqr = iqr,
                min = sorted.first(),
                max = sorted.last(),
                relativeSpread = relativeSpread,
                p25 = p25,
                p75 = p75
            )
        }
    }
}

/**
 * Aggregated stability summary for a controlled `K`-run repeatability batch (`SBA-0005`).
 */
data class RepeatabilityBatchSummary(
    val batchId: String,
    val endpointId: String,
    val endpointRegion: String,
    val testMethodVersion: String,
    val runCount: Int,
    val completedOrPartialRuns: Int,
    val downloadBps: MetricSpread,
    val uploadBps: MetricSpread,
    val latencyMs: MetricSpread,
    val jitterMs: MetricSpread,
    val dnsDurationMs: MetricSpread,
    val anomalyFlags: Set<QualityFlag>,
    val statusHistogram: Map<MeasurementStatus, Int>
)

/**
 * Cross-endpoint bias isolation between a primary and secondary endpoint batch
 * (`docs/phase0/MEASUREMENT_PROTOTYPE_PLAN.md` Sec 7.1 / Sec 9 step 8).
 */
data class EndpointBiasComparison(
    val primary: RepeatabilityBatchSummary,
    val secondary: RepeatabilityBatchSummary,
    val downloadMedianDeltaBps: Double?,
    val uploadMedianDeltaBps: Double?,
    val latencyMedianDeltaMs: Double?,
    val jitterMedianDeltaMs: Double?,
    val dnsMedianDeltaMs: Double?,
    val sameMethodVersion: Boolean,
    val distinctEndpoints: Boolean
)

/**
 * Pure analysis helpers for Phase 0 (`SBA-0005`) measurement repeatability & endpoint bias.
 *
 * Does not perform network I/O — operates on already-captured [PerformanceMeasurement] runs
 * so physical-device evidence can be recorded into the Sec 9.1 template once devices are available.
 */
object RepeatabilityAnalyzer {

    /**
     * Summarizes a fixed-condition batch of measurement runs for one endpoint/method.
     *
     * Requires non-blank [batchId]. Runs with blank/mismatched `endpointId` are rejected.
     * Cancelled/failed runs still contribute to [RepeatabilityBatchSummary.statusHistogram]
     * and [RepeatabilityBatchSummary.anomalyFlags], but null metrics are excluded from spreads.
     */
    fun summarizeBatch(
        batchId: String,
        runs: List<PerformanceMeasurement>,
        expectedEndpointId: String? = null
    ): RepeatabilityBatchSummary {
        require(batchId.isNotBlank()) { "batchId must not be blank" }
        require(runs.isNotEmpty()) { "runs must not be empty" }

        val endpointId = expectedEndpointId ?: runs.first().endpointId
        require(endpointId.isNotBlank()) { "endpointId must not be blank" }
        require(runs.all { it.endpointId == endpointId }) {
            "All runs must share endpointId=$endpointId"
        }

        val endpointRegion = runs.first().endpointRegion
        val methodVersions = runs.map { it.testMethodVersion }.toSet()
        val testMethodVersion = methodVersions.singleOrNull()
            ?: error("Batch mixes testMethodVersion values: $methodVersions")

        val anomalyFlags = linkedSetOf<QualityFlag>()
        runs.forEach { run ->
            anomalyFlags += run.qualityFlags.filter {
                it != QualityFlag.VALID && it != QualityFlag.DEVICE_REPORTED
            }
        }

        val statusHistogram = runs.groupingBy { it.status }.eachCount()
        val completedOrPartial = runs.count {
            it.status == MeasurementStatus.COMPLETED || it.status == MeasurementStatus.PARTIAL
        }

        return RepeatabilityBatchSummary(
            batchId = batchId,
            endpointId = endpointId,
            endpointRegion = endpointRegion,
            testMethodVersion = testMethodVersion,
            runCount = runs.size,
            completedOrPartialRuns = completedOrPartial,
            downloadBps = MetricSpread.fromValues(runs.mapNotNull { it.downloadBps?.toDouble() }),
            uploadBps = MetricSpread.fromValues(runs.mapNotNull { it.uploadBps?.toDouble() }),
            latencyMs = MetricSpread.fromValues(runs.mapNotNull { it.latencyMs }),
            jitterMs = MetricSpread.fromValues(runs.mapNotNull { it.jitterMs }),
            dnsDurationMs = MetricSpread.fromValues(runs.mapNotNull { it.dnsDurationMs }),
            anomalyFlags = anomalyFlags,
            statusHistogram = statusHistogram
        )
    }

    /**
     * Compares primary vs secondary endpoint batches for path/endpoint bias isolation.
     */
    fun compareEndpoints(
        primary: RepeatabilityBatchSummary,
        secondary: RepeatabilityBatchSummary
    ): EndpointBiasComparison = EndpointBiasComparison(
        primary = primary,
        secondary = secondary,
        downloadMedianDeltaBps = delta(primary.downloadBps.median, secondary.downloadBps.median),
        uploadMedianDeltaBps = delta(primary.uploadBps.median, secondary.uploadBps.median),
        latencyMedianDeltaMs = delta(primary.latencyMs.median, secondary.latencyMs.median),
        jitterMedianDeltaMs = delta(primary.jitterMs.median, secondary.jitterMs.median),
        dnsMedianDeltaMs = delta(primary.dnsDurationMs.median, secondary.dnsDurationMs.median),
        sameMethodVersion = primary.testMethodVersion == secondary.testMethodVersion,
        distinctEndpoints = primary.endpointId != secondary.endpointId
    )

    /**
     * Formats a markdown table row matching the Sec 9.1 evidence template columns
     * (device/access/date left as placeholders for physical capture).
     */
    fun formatEvidenceRow(
        summary: RepeatabilityBatchSummary,
        deviceOs: String = "*TBD*",
        accessPath: String = "*TBD*",
        dateUtc: String = "—"
    ): String {
        fun mbps(spread: MetricSpread): String {
            val median = spread.median ?: return "*n/a*"
            val iqr = spread.iqr
            val medianMbps = median / 1_000_000.0
            return if (iqr != null) {
                String.format(Locale.US, "%.2f / %.2f", medianMbps, iqr / 1_000_000.0)
            } else {
                String.format(Locale.US, "%.2f / *n/a*", medianMbps)
            }
        }

        fun ms(spread: MetricSpread): String {
            val median = spread.median ?: return "*n/a*"
            val iqr = spread.iqr
            return if (iqr != null) {
                String.format(Locale.US, "%.1f / %.1f", median, iqr)
            } else {
                String.format(Locale.US, "%.1f / *n/a*", median)
            }
        }

        fun msMedianOnly(spread: MetricSpread): String =
            spread.median?.let { String.format(Locale.US, "%.1f", it) } ?: "*n/a*"

        val anomalies = if (summary.anomalyFlags.isEmpty()) {
            "none"
        } else {
            summary.anomalyFlags.joinToString(",") { it.name }
        }

        return listOf(
            summary.batchId,
            deviceOs,
            accessPath,
            "${summary.endpointId} (${summary.endpointRegion})",
            summary.testMethodVersion,
            summary.runCount.toString(),
            mbps(summary.downloadBps),
            mbps(summary.uploadBps),
            ms(summary.latencyMs),
            msMedianOnly(summary.jitterMs),
            msMedianOnly(summary.dnsDurationMs),
            anomalies,
            dateUtc
        ).joinToString(" | ", prefix = "| ", postfix = " |")
    }

    private fun delta(a: Double?, b: Double?): Double? =
        if (a != null && b != null) a - b else null

    /**
     * Absolute relative median delta `|a - b| / max(|a|, |b|)` for bias magnitude checks.
     * Returns null when either value is missing or both are zero.
     */
    fun relativeMedianDelta(a: Double?, b: Double?): Double? {
        if (a == null || b == null) return null
        val denom = maxOf(abs(a), abs(b))
        if (denom == 0.0) return null
        return abs(a - b) / denom
    }
}
