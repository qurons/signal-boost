package ai.signalboost.diagnostics

import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.MethodComparability
import kotlinx.serialization.Serializable

/**
 * Local Personal Baseline Engine (V1.1, EPIC-09, ADR-005).
 *
 * Computes per-transport personal performance & radio baselines strictly from on-device
 * session history (zero cloud/GPS/crowd requirement) and evaluates whether a current session
 * is better, typical, or worse than the user's usual experience.
 */
@Serializable
enum class BaselineStatus {
    READY,
    INSUFFICIENT_HISTORY
}

@Serializable
enum class BaselineDeviation {
    BETTER_THAN_USUAL,
    TYPICAL,
    WORSE_THAN_USUAL,
    INSUFFICIENT_HISTORY,
    NOT_COMPARABLE
}

@Serializable
data class MetricBaselineSummary(
    val sampleCount: Int,
    val median: Double,
    val p25: Double,
    val p75: Double
)

@Serializable
data class PersonalBaselineProfile(
    val baselineVersion: String = PersonalBaselineEngine.BASELINE_VERSION,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology? = null,
    val status: BaselineStatus,
    val sessionCount: Int,
    val minSessionsRequired: Int,
    val confidence: ConfidenceBand,
    val downloadMbps: MetricBaselineSummary? = null,
    val uploadMbps: MetricBaselineSummary? = null,
    val latencyMs: MetricBaselineSummary? = null,
    val signalDbm: MetricBaselineSummary? = null,
    val distinctEndpoints: Set<String> = emptySet(),
    val distinctMethodVersions: Set<String> = emptySet(),
    val caveats: List<String> = emptyList()
)

@Serializable
data class PersonalBaselineEvaluation(
    val sessionId: String,
    val profile: PersonalBaselineProfile,
    val methodComparability: MethodComparability,
    val deviation: BaselineDeviation,
    val downloadDeltaPct: Double? = null,
    val uploadDeltaPct: Double? = null,
    val latencyDeltaMs: Double? = null,
    val signalDeltaDbm: Double? = null,
    val notes: List<String> = emptyList()
)

object PersonalBaselineEngine {

    const val BASELINE_VERSION: String = "baseline-1.0.0"
    const val DEFAULT_MIN_SESSIONS: Int = 3

    private val UNUSABLE_MEASUREMENT_FLAGS = setOf(
        QualityFlag.CANCELLED,
        QualityFlag.TIMEOUT,
        QualityFlag.TRANSPORT_CHANGED,
        QualityFlag.ENDPOINT_UNHEALTHY
    )

    private val PRIMARY_SIGNAL_CODES = setOf("LTE_RSRP", "LTE_RSRP_DBM", "NR_SS_RSRP", "WIFI_RSSI")

    /**
     * Builds a personal baseline profile for [transport] (and optional [radioTechnology])
     * from the provided historical [sessions].
     */
    fun buildProfile(
        sessions: List<DiagnosticSession>,
        transport: NetworkTransport,
        radioTechnology: RadioTechnology? = null,
        minSessions: Int = DEFAULT_MIN_SESSIONS,
        excludeSessionId: String? = null
    ): PersonalBaselineProfile {
        require(minSessions >= 1) { "minSessions must be >= 1" }

        val matching = sessions.filter { session ->
            session.sessionId != excludeSessionId &&
                session.transport == transport &&
                (radioTechnology == null || session.radioTechnology == radioTechnology)
        }

        val dlSamples = mutableListOf<Double>()
        val ulSamples = mutableListOf<Double>()
        val rttSamples = mutableListOf<Double>()
        val signalSamples = mutableListOf<Double>()
        val endpoints = linkedSetOf<String>()
        val methodVersions = linkedSetOf<String>()

        var usableSessionCount = 0
        for (session in matching) {
            val perf = session.latestUsableMeasurement()
            val signal = session.primarySignalDbm()
            if (perf == null && signal == null) continue

            usableSessionCount++
            if (perf != null) {
                endpoints += perf.endpointId
                methodVersions += perf.testMethodVersion
                perf.downloadBps?.takeIf { it > 0L }?.let { dlSamples += it / 1_000_000.0 }
                perf.uploadBps?.takeIf { it > 0L }?.let { ulSamples += it / 1_000_000.0 }
                perf.latencyMs?.takeIf { it > 0.0 }?.let { rttSamples += it }
            }
            if (signal != null) {
                signalSamples += signal
            }
        }

        val status = if (usableSessionCount >= minSessions) {
            BaselineStatus.READY
        } else {
            BaselineStatus.INSUFFICIENT_HISTORY
        }

        val caveats = mutableListOf<String>()
        if (status == BaselineStatus.INSUFFICIENT_HISTORY) {
            caveats += "Need at least $minSessions completed sessions on $transport (have $usableSessionCount)."
        } else if (usableSessionCount < 5) {
            caveats += "Baseline is based on a small sample ($usableSessionCount sessions) and will stabilize with more tests."
        }
        if (endpoints.size > 1) {
            caveats += "Historical sessions used ${endpoints.size} different measurement endpoints."
        }
        if (methodVersions.size > 1) {
            caveats += "Historical sessions span ${methodVersions.size} measurement method versions."
        }

        val confidence = when {
            status != BaselineStatus.READY -> ConfidenceBand.LOW
            usableSessionCount >= 10 && endpoints.size <= 1 && methodVersions.size <= 1 -> ConfidenceBand.HIGH
            usableSessionCount >= 5 -> ConfidenceBand.MEDIUM
            else -> ConfidenceBand.LOW
        }

        return PersonalBaselineProfile(
            transport = transport,
            radioTechnology = radioTechnology,
            status = status,
            sessionCount = usableSessionCount,
            minSessionsRequired = minSessions,
            confidence = confidence,
            downloadMbps = dlSamples.toBaselineSummary(),
            uploadMbps = ulSamples.toBaselineSummary(),
            latencyMs = rttSamples.toBaselineSummary(),
            signalDbm = signalSamples.toBaselineSummary(),
            distinctEndpoints = endpoints,
            distinctMethodVersions = methodVersions,
            caveats = caveats
        )
    }

    /**
     * Evaluates [current] against the user's personal baseline derived from [history]
     * (automatically excluding [current] itself from the baseline).
     */
    fun evaluateAgainstBaseline(
        current: DiagnosticSession,
        history: List<DiagnosticSession>,
        matchRadioTechnology: Boolean = false,
        minSessions: Int = DEFAULT_MIN_SESSIONS
    ): PersonalBaselineEvaluation {
        val profile = buildProfile(
            sessions = history,
            transport = current.transport,
            radioTechnology = if (matchRadioTechnology) current.radioTechnology else null,
            minSessions = minSessions,
            excludeSessionId = current.sessionId
        )

        val notes = profile.caveats.toMutableList()
        if (profile.status != BaselineStatus.READY) {
            return PersonalBaselineEvaluation(
                sessionId = current.sessionId,
                profile = profile,
                methodComparability = MethodComparability.NOT_COMPARABLE,
                deviation = BaselineDeviation.INSUFFICIENT_HISTORY,
                notes = notes
            )
        }

        val currentPerf = current.latestUsableMeasurement()
        val currentSignal = current.primarySignalDbm()
        if (currentPerf == null && currentSignal == null) {
            notes += "Current session has no completed measurement or radio signal metric to compare."
            return PersonalBaselineEvaluation(
                sessionId = current.sessionId,
                profile = profile,
                methodComparability = MethodComparability.NOT_COMPARABLE,
                deviation = BaselineDeviation.NOT_COMPARABLE,
                notes = notes
            )
        }

        val endpointMismatch = currentPerf != null &&
            profile.distinctEndpoints.isNotEmpty() &&
            currentPerf.endpointId !in profile.distinctEndpoints
        val versionMismatch = currentPerf != null &&
            profile.distinctMethodVersions.isNotEmpty() &&
            currentPerf.testMethodVersion !in profile.distinctMethodVersions

        if (endpointMismatch) {
            notes += "Current session endpoint (${currentPerf.endpointId}) differs from historical baseline endpoints."
        }
        if (versionMismatch) {
            notes += "Current session method version (${currentPerf.testMethodVersion}) differs from historical baseline versions."
        }

        val comparability = when {
            endpointMismatch || versionMismatch || profile.distinctEndpoints.size > 1 || profile.distinctMethodVersions.size > 1 ->
                MethodComparability.PARTIALLY_COMPARABLE
            currentPerf == null -> MethodComparability.PARTIALLY_COMPARABLE
            else -> MethodComparability.COMPARABLE
        }

        val dlDeltaPct = computePctDelta(
            baseline = profile.downloadMbps?.median,
            current = currentPerf?.downloadBps?.takeIf { it > 0L }?.let { it / 1_000_000.0 }
        )
        val ulDeltaPct = computePctDelta(
            baseline = profile.uploadMbps?.median,
            current = currentPerf?.uploadBps?.takeIf { it > 0L }?.let { it / 1_000_000.0 }
        )
        val latDeltaMs = if (profile.latencyMs != null && currentPerf?.latencyMs != null) {
            currentPerf.latencyMs!! - profile.latencyMs.median
        } else null
        val signalDeltaDbm = if (profile.signalDbm != null && currentSignal != null) {
            currentSignal - profile.signalDbm.median
        } else null

        val deviation = when {
            dlDeltaPct == null && latDeltaMs == null && signalDeltaDbm == null -> BaselineDeviation.NOT_COMPARABLE
            (dlDeltaPct != null && dlDeltaPct <= -25.0) ||
                (latDeltaMs != null && latDeltaMs >= 25.0) ||
                (signalDeltaDbm != null && signalDeltaDbm <= -6.0) -> BaselineDeviation.WORSE_THAN_USUAL
            (dlDeltaPct != null && dlDeltaPct >= 25.0) ||
                (latDeltaMs != null && latDeltaMs <= -25.0) ||
                (signalDeltaDbm != null && signalDeltaDbm >= 6.0) -> BaselineDeviation.BETTER_THAN_USUAL
            else -> BaselineDeviation.TYPICAL
        }

        return PersonalBaselineEvaluation(
            sessionId = current.sessionId,
            profile = profile,
            methodComparability = comparability,
            deviation = deviation,
            downloadDeltaPct = dlDeltaPct,
            uploadDeltaPct = ulDeltaPct,
            latencyDeltaMs = latDeltaMs,
            signalDeltaDbm = signalDeltaDbm,
            notes = notes
        )
    }

    private fun DiagnosticSession.latestUsableMeasurement(): PerformanceMeasurement? {
        return measurements.lastOrNull { m ->
            m.status == MeasurementStatus.COMPLETED &&
                m.qualityFlags.none { it in UNUSABLE_MEASUREMENT_FLAGS }
        }
    }

    private fun DiagnosticSession.primarySignalDbm(): Double? {
        return snapshots.asReversed()
            .asSequence()
            .flatMap { it.metrics.asSequence() }
            .firstOrNull { it.code in PRIMARY_SIGNAL_CODES && it.numericValue != null }
            ?.numericValue
    }

    private fun computePctDelta(baseline: Double?, current: Double?): Double? {
        if (baseline == null || current == null || baseline <= 0.0) return null
        return ((current - baseline) / baseline) * 100.0
    }

    private fun List<Double>.toBaselineSummary(): MetricBaselineSummary? {
        if (isEmpty()) return null
        val sorted = sorted()
        return MetricBaselineSummary(
            sampleCount = sorted.size,
            median = sorted.quantile(0.50),
            p25 = sorted.quantile(0.25),
            p75 = sorted.quantile(0.75)
        )
    }

    private fun List<Double>.quantile(q: Double): Double {
        if (size == 1) return first()
        val pos = q * (size - 1)
        val lower = pos.toInt()
        val upper = (lower + 1).coerceAtMost(lastIndex)
        val fraction = pos - lower
        return this[lower] + fraction * (this[upper] - this[lower])
    }
}
