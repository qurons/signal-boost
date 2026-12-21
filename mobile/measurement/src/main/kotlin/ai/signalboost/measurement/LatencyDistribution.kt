package ai.signalboost.measurement

/**
 * RTT sample distribution statistics for a single measurement run
 * (SignalDoc/11_MEASUREMENT_METHODOLOGY.md Sec 4; `docs/phase0/MEASUREMENT_PROTOTYPE_PLAN.md` Sec 3.2).
 *
 * A single ping is never treated as a latency profile. [medianMs] is the primary rule input;
 * spread metrics support Pro Mode inspection and repeatability analysis.
 */
data class LatencyDistribution(
    val sampleCount: Int,
    val timeoutCount: Int = 0,
    val minMs: Double? = null,
    val medianMs: Double? = null,
    val p90Ms: Double? = null,
    val p95Ms: Double? = null,
    val maxMs: Double? = null
) {
    companion object {
        /**
         * Builds a distribution from chronological successful RTT samples.
         * Timed-out probes are counted separately and never fabricated as `0 ms`.
         */
        fun fromSamples(
            successfulRttMs: List<Double>,
            timeoutCount: Int = 0
        ): LatencyDistribution {
            require(timeoutCount >= 0) { "timeoutCount must be >= 0" }
            if (successfulRttMs.isEmpty()) {
                return LatencyDistribution(sampleCount = 0, timeoutCount = timeoutCount)
            }
            val sorted = successfulRttMs.sorted()
            return LatencyDistribution(
                sampleCount = sorted.size,
                timeoutCount = timeoutCount,
                minMs = sorted.first(),
                medianMs = PerformanceMeasurementEngine.computeMedian(sorted),
                p90Ms = computePercentile(sorted, 0.90),
                p95Ms = computePercentile(sorted, 0.95),
                maxMs = sorted.last()
            )
        }

        /**
         * Nearest-rank percentile over a non-empty sorted ascending sample list.
         * [percentile] is in `(0.0, 1.0]`.
         */
        fun computePercentile(sortedAscending: List<Double>, percentile: Double): Double? {
            if (sortedAscending.isEmpty()) return null
            require(percentile > 0.0 && percentile <= 1.0) {
                "percentile must be in (0.0, 1.0], got $percentile"
            }
            val rank = kotlin.math.ceil(percentile * sortedAscending.size).toInt()
                .coerceIn(1, sortedAscending.size)
            return sortedAscending[rank - 1]
        }
    }
}
