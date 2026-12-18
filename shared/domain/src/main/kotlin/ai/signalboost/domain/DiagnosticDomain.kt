package ai.signalboost.domain

import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.HypothesisCode
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.OverallStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.contracts.Severity
import kotlinx.serialization.Serializable

/**
 * Core domain entities and value objects (SignalDoc/08_SDD_DATA_MODEL.md Sec 1).
 */

@Serializable
enum class SessionStatus { CREATED, IN_PROGRESS, COMPLETED, PARTIAL, FAILED }

@Serializable
enum class MethodComparability { COMPARABLE, PARTIALLY_COMPARABLE, NOT_COMPARABLE }

@Serializable
enum class ComparisonOutcome { IMPROVED, UNCHANGED, DEGRADED, INCONCLUSIVE }

@Serializable
data class DiagnosticFinding(
    val findingId: String,
    val ruleId: String,
    val ruleVersion: String,
    val category: HypothesisCode,
    val severity: Severity,
    val confidence: ConfidenceBand,
    val evidenceRefs: List<String>,
    val limitations: List<String>,
    val alternativeHypotheses: List<String> = emptyList(),
    val allowedActionCodes: List<ActionCode>
)

/**
 * Component scores kept strictly separate (SignalDoc/01_PRODUCT_STRATEGY_PRD.md Sec 9).
 * Missing dimensions remain null — NEVER imputed as 0.
 */
@Serializable
data class ComponentScores(
    val scoringVersion: String = "score-1.0.0",
    val radioQuality: Int? = null,
    val internetPerformance: Int? = null,
    val stability: Int? = null,
    val dnsReachability: Int? = null,
    val dataCompleteness: Int
)

@Serializable
data class DiagnosticReport(
    val sessionId: String,
    val diagnosisVersion: String = "diag-1.0.0",
    val rulesetVersion: String = "rules-1.0.0",
    val scoringVersion: String = "score-1.0.0",
    val findings: List<DiagnosticFinding>,
    val componentScores: ComponentScores,
    val overallStatus: OverallStatus,
    val confidence: ConfidenceBand,
    val unknowns: List<String>,
    val createdAtIso: String
)

@Serializable
data class RetestComparison(
    val comparisonId: String,
    val baselineSessionId: String,
    val retestSessionId: String,
    val actionTakenCode: ActionCode? = null,
    val methodComparability: MethodComparability,
    val differences: List<String>,
    val downloadDeltaPct: Double? = null,
    val uploadDeltaPct: Double? = null,
    val latencyDeltaMs: Double? = null,
    val rsrpDeltaDbm: Double? = null,
    val outcome: ComparisonOutcome,
    val createdAtIso: String
)

@Serializable
data class DiagnosticSession(
    val sessionId: String,
    val clientSessionId: String,
    val platform: Platform,
    val appVersion: String,
    val osVersion: String,
    val deviceFamily: String? = null,
    val capabilityProfileVersion: String,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology? = null,
    val startedAtIso: String,
    val completedAtIso: String? = null,
    val status: SessionStatus,
    val snapshots: List<NetworkSnapshot> = emptyList(),
    val measurements: List<PerformanceMeasurement> = emptyList(),
    val report: DiagnosticReport? = null
)

sealed interface AppResult<out T> {
    data class Ok<T>(val value: T) : AppResult<T>
    data class Err(
        val code: String,
        val messageKey: String,
        val retryable: Boolean = false,
        val detail: String? = null
    ) : AppResult<Nothing>
}
