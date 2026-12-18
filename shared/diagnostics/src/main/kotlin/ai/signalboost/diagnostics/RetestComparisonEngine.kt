package ai.signalboost.diagnostics

import ai.signalboost.contracts.ActionCode
import ai.signalboost.domain.ComparisonOutcome
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.MethodComparability
import ai.signalboost.domain.RetestComparison
import java.time.Instant
import java.util.UUID

/**
 * Before/After Retest Comparison Engine (FR-HIS-004, SignalDoc/11_MEASUREMENT_METHODOLOGY.md Sec 11).
 * Explicitly evaluates method comparability and annotates transport/endpoint/version differences.
 */
object RetestComparisonEngine {

    fun compare(
        baseline: DiagnosticSession,
        retest: DiagnosticSession,
        actionTakenCode: ActionCode? = null,
        comparedAtIso: String = Instant.now().toString()
    ): RetestComparison {
        val differences = mutableListOf<String>()

        if (baseline.transport != retest.transport) {
            differences += "Transport changed (${baseline.transport} -> ${retest.transport})."
        }
        if (baseline.radioTechnology != retest.radioTechnology) {
            differences += "Radio technology changed (${baseline.radioTechnology} -> ${retest.radioTechnology})."
        }

        val basePerf = baseline.measurements.lastOrNull()
        val retestPerf = retest.measurements.lastOrNull()

        if (basePerf?.endpointId != retestPerf?.endpointId) {
            differences += "Test endpoint changed (${basePerf?.endpointId} -> ${retestPerf?.endpointId})."
        }
        if (basePerf?.testMethodVersion != retestPerf?.testMethodVersion) {
            differences += "Measurement method version changed (${basePerf?.testMethodVersion} -> ${retestPerf?.testMethodVersion})."
        }

        val comparability = when {
            baseline.transport != retest.transport -> MethodComparability.NOT_COMPARABLE
            basePerf == null || retestPerf == null -> MethodComparability.PARTIALLY_COMPARABLE
            basePerf.endpointId != retestPerf.endpointId || basePerf.testMethodVersion != retestPerf.testMethodVersion ->
                MethodComparability.PARTIALLY_COMPARABLE
            else -> MethodComparability.COMPARABLE
        }

        val dlDeltaPct = computePctDelta(basePerf?.downloadBps?.toDouble(), retestPerf?.downloadBps?.toDouble())
        val ulDeltaPct = computePctDelta(basePerf?.uploadBps?.toDouble(), retestPerf?.uploadBps?.toDouble())
        val latDeltaMs = if (basePerf?.latencyMs != null && retestPerf?.latencyMs != null) {
            retestPerf.latencyMs!! - basePerf.latencyMs!!
        } else null

        val baseRsrp = baseline.snapshots.flatMap { it.metrics }
            .firstOrNull { it.code == "LTE_RSRP" || it.code == "NR_SS_RSRP" || it.code == "WIFI_RSSI" }
            ?.numericValue
        val retestRsrp = retest.snapshots.flatMap { it.metrics }
            .firstOrNull { it.code == "LTE_RSRP" || it.code == "NR_SS_RSRP" || it.code == "WIFI_RSSI" }
            ?.numericValue
        val rsrpDelta = if (baseRsrp != null && retestRsrp != null) retestRsrp - baseRsrp else null

        val outcome = when {
            comparability == MethodComparability.NOT_COMPARABLE -> ComparisonOutcome.INCONCLUSIVE
            dlDeltaPct == null && latDeltaMs == null && rsrpDelta == null -> ComparisonOutcome.INCONCLUSIVE
            (dlDeltaPct != null && dlDeltaPct >= 20.0) ||
                (latDeltaMs != null && latDeltaMs <= -25.0) ||
                (rsrpDelta != null && rsrpDelta >= 6.0) -> ComparisonOutcome.IMPROVED
            (dlDeltaPct != null && dlDeltaPct <= -20.0) ||
                (latDeltaMs != null && latDeltaMs >= 25.0) ||
                (rsrpDelta != null && rsrpDelta <= -6.0) -> ComparisonOutcome.DEGRADED
            else -> ComparisonOutcome.UNCHANGED
        }

        return RetestComparison(
            comparisonId = UUID.randomUUID().toString(),
            baselineSessionId = baseline.sessionId,
            retestSessionId = retest.sessionId,
            actionTakenCode = actionTakenCode,
            methodComparability = comparability,
            differences = differences,
            downloadDeltaPct = dlDeltaPct,
            uploadDeltaPct = ulDeltaPct,
            latencyDeltaMs = latDeltaMs,
            rsrpDeltaDbm = rsrpDelta,
            outcome = outcome,
            createdAtIso = comparedAtIso
        )
    }

    private fun computePctDelta(before: Double?, after: Double?): Double? {
        if (before == null || after == null || before <= 0.0) return null
        return ((after - before) / before) * 100.0
    }
}
