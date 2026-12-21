package ai.signalboost.measurement

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag

/**
 * Result of comparing disclosed pre-test MB range vs observed transfer bytes (`SBA-0006` checklist).
 */
data class DisclosureComplianceResult(
    val disclosedMinMb: Double,
    val disclosedMaxMb: Double,
    val actualTransferMb: Double,
    val withinDisclosedBounds: Boolean,
    val underHardByteCap: Boolean,
    val hardByteCapBytes: Long
)

/**
 * Aggregate compliance summary for a controlled diagnostic batch (software-side checks only).
 */
data class BatchBudgetCompliance(
    val runCount: Int,
    val totalTransferBytes: Long,
    val maxSingleRunTransferBytes: Long,
    val allUnderHardByteCap: Boolean,
    val cancelledRunCount: Int,
    val cancelledRunsStopByteGrowth: Boolean,
    val disclosureChecks: List<DisclosureComplianceResult>,
    val allDisclosuresMatchActual: Boolean
)

/**
 * Offline `SBA-0006` budget compliance helpers.
 *
 * Does not read device `batterystats` / `TrafficStats` — those remain physical-device evidence.
 * Validates software-enforceable guardrails: hard byte cap, disclosure bounds, cancel accounting.
 */
object BudgetComplianceAnalyzer {

    fun totalTransferBytes(measurement: PerformanceMeasurement): Long =
        measurement.bytesDownloaded.coerceAtLeast(0L) + measurement.bytesUploaded.coerceAtLeast(0L)

    /**
     * Checks observed application-payload transfer bytes against the pre-test disclosure and hard cap.
     *
     * [PerformanceMeasurement.bytesDownloaded]/[PerformanceMeasurement.bytesUploaded] count
     * payload only; the disclosed range also budgets DNS/RTT/health probe overhead. Therefore
     * compliance requires **not exceeding** the disclosed maximum (plus a small epsilon). Falling
     * below the disclosed minimum is expected when probes are excluded from observed totals.
     */
    fun checkDisclosure(
        measurement: PerformanceMeasurement,
        disclosedRangeMb: ClosedFloatingPointRange<Double>,
        hardByteCapBytes: Long = MeasurementBudgetTargets.STANDARD_HARD_BYTE_CAP
    ): DisclosureComplianceResult {
        val actualBytes = totalTransferBytes(measurement)
        val actualMb = actualBytes / MeasurementConfig.BYTES_PER_MEGABYTE
        val epsilonMb = 0.001
        val within = actualMb <= disclosedRangeMb.endInclusive + epsilonMb
        return DisclosureComplianceResult(
            disclosedMinMb = disclosedRangeMb.start,
            disclosedMaxMb = disclosedRangeMb.endInclusive,
            actualTransferMb = actualMb,
            withinDisclosedBounds = within,
            underHardByteCap = actualBytes <= hardByteCapBytes,
            hardByteCapBytes = hardByteCapBytes
        )
    }

    /**
     * Evaluates a batch that should include standard full diagnoses and optional cancelled runs
     * (`MEASUREMENT_PROTOTYPE_PLAN` Sec 10.2).
     *
     * [cancelledRunsStopByteGrowth] is true when every CANCELLED run either has zero transfer bytes
     * or carries `QualityFlag.CANCELLED` with finite recorded bytes (partial accounting allowed;
     * growth after cancel is a device-level assertion outside this helper).
     */
    fun evaluateBatch(
        runs: List<PerformanceMeasurement>,
        disclosedRangeByMeasurementId: Map<String, ClosedFloatingPointRange<Double>> = emptyMap(),
        hardByteCapBytes: Long = MeasurementBudgetTargets.STANDARD_HARD_BYTE_CAP
    ): BatchBudgetCompliance {
        require(runs.isNotEmpty()) { "runs must not be empty" }

        val transferTotals = runs.map { totalTransferBytes(it) }
        val cancelled = runs.filter { it.status == MeasurementStatus.CANCELLED }
        val cancelledStopGrowth = cancelled.all { run ->
            QualityFlag.CANCELLED in run.qualityFlags &&
                run.bytesDownloaded >= 0L &&
                run.bytesUploaded >= 0L
        }

        val disclosures = runs.mapNotNull { run ->
            val range = disclosedRangeByMeasurementId[run.measurementId] ?: return@mapNotNull null
            checkDisclosure(run, range, hardByteCapBytes)
        }

        return BatchBudgetCompliance(
            runCount = runs.size,
            totalTransferBytes = transferTotals.sum(),
            maxSingleRunTransferBytes = transferTotals.maxOrNull() ?: 0L,
            allUnderHardByteCap = transferTotals.all { it <= hardByteCapBytes },
            cancelledRunCount = cancelled.size,
            cancelledRunsStopByteGrowth = cancelled.isEmpty() || cancelledStopGrowth,
            disclosureChecks = disclosures,
            allDisclosuresMatchActual = disclosures.isNotEmpty() && disclosures.all { it.withinDisclosedBounds }
        )
    }

    /**
     * Returns remaining payload budget after [bytesAlreadyUsed], never negative.
     */
    fun remainingByteBudget(hardByteCapBytes: Long, bytesAlreadyUsed: Long): Long =
        (hardByteCapBytes - bytesAlreadyUsed.coerceAtLeast(0L)).coerceAtLeast(0L)

    /**
     * Caps a configured payload so the next transfer cannot exceed the remaining hard byte budget.
     */
    fun cappedTargetBytes(requestedBytes: Long, remainingBudgetBytes: Long): Long {
        require(requestedBytes >= 0L) { "requestedBytes must be >= 0" }
        return requestedBytes.coerceAtMost(remainingBudgetBytes.coerceAtLeast(0L))
    }
}
