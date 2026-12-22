package ai.signalboost.diagnostics

import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.domain.DiagnosticSession
import kotlinx.serialization.Serializable

/**
 * Multi-Endpoint Comparison Engine (EPIC-09, RSK-004, SignalDoc/11_MEASUREMENT_METHODOLOGY.md).
 *
 * Compares measurements taken against >= 2 distinct server endpoints within the same session
 * to distinguish local access-network bottlenecks from single-endpoint or remote-path bias.
 */
@Serializable
enum class MultiEndpointVerdict {
    CONSISTENT_ACROSS_ENDPOINTS,
    ACCESS_NETWORK_OR_LOCAL_BOTTLENECK,
    REMOTE_PATH_OR_ENDPOINT_BIAS,
    INSUFFICIENT_ENDPOINTS
}

@Serializable
data class EndpointMeasurementSummary(
    val endpointId: String,
    val endpointRegion: String,
    val protocol: String,
    val testMethodVersion: String,
    val downloadMbps: Double? = null,
    val uploadMbps: Double? = null,
    val latencyMs: Double? = null
)

@Serializable
data class MultiEndpointComparisonResult(
    val engineVersion: String = MultiEndpointComparisonEngine.ENGINE_VERSION,
    val sessionId: String,
    val verdict: MultiEndpointVerdict,
    val confidence: ConfidenceBand,
    val endpoints: List<EndpointMeasurementSummary>,
    val downloadRatioMaxToMin: Double? = null,
    val latencySpreadMs: Double? = null,
    val notes: List<String> = emptyList()
)

object MultiEndpointComparisonEngine {

    const val ENGINE_VERSION: String = "multi-ep-1.0.0"

    private val UNUSABLE_FLAGS = setOf(
        QualityFlag.CANCELLED,
        QualityFlag.TIMEOUT,
        QualityFlag.TRANSPORT_CHANGED,
        QualityFlag.ENDPOINT_UNHEALTHY
    )

    private const val DIVERGENCE_DOWNLOAD_RATIO_THRESHOLD = 2.0
    private const val DIVERGENCE_LATENCY_SPREAD_MS = 60.0
    private const val POOR_DOWNLOAD_MBPS_THRESHOLD = 5.0
    private const val POOR_LATENCY_MS_THRESHOLD = 100.0

    fun compare(session: DiagnosticSession): MultiEndpointComparisonResult {
        return compareMeasurements(session.sessionId, session.measurements)
    }

    fun compareMeasurements(
        sessionId: String,
        measurements: List<PerformanceMeasurement>
    ): MultiEndpointComparisonResult {
        val usableByEndpoint = linkedMapOf<String, PerformanceMeasurement>()
        for (m in measurements) {
            if (m.status != MeasurementStatus.COMPLETED) continue
            if (m.qualityFlags.any { it in UNUSABLE_FLAGS }) continue
            // Keep latest completed usable measurement per distinct endpoint
            usableByEndpoint[m.endpointId] = m
        }

        val summaries = usableByEndpoint.values.map { m ->
            EndpointMeasurementSummary(
                endpointId = m.endpointId,
                endpointRegion = m.endpointRegion,
                protocol = m.protocol,
                testMethodVersion = m.testMethodVersion,
                downloadMbps = m.downloadBps?.takeIf { it > 0L }?.let { it / 1_000_000.0 },
                uploadMbps = m.uploadBps?.takeIf { it > 0L }?.let { it / 1_000_000.0 },
                latencyMs = m.latencyMs?.takeIf { it > 0.0 }
            )
        }

        if (summaries.size < 2) {
            return MultiEndpointComparisonResult(
                sessionId = sessionId,
                verdict = MultiEndpointVerdict.INSUFFICIENT_ENDPOINTS,
                confidence = ConfidenceBand.LOW,
                endpoints = summaries,
                notes = listOf(
                    "Need completed usable measurements from at least 2 distinct endpoints (have ${summaries.size})."
                )
            )
        }

        val notes = mutableListOf<String>()
        val protocols = summaries.mapTo(linkedSetOf()) { it.protocol }
        val versions = summaries.mapTo(linkedSetOf()) { it.testMethodVersion }
        if (protocols.size > 1) {
            notes += "Endpoints used different protocols (${protocols.joinToString(", ")}); interpret variance with caution."
        }
        if (versions.size > 1) {
            notes += "Endpoints used different measurement method versions (${versions.joinToString(", ")})."
        }

        val dlValues = summaries.mapNotNull { it.downloadMbps }
        val latValues = summaries.mapNotNull { it.latencyMs }

        val dlRatio = if (dlValues.size >= 2) {
            val minDl = dlValues.min()
            val maxDl = dlValues.max()
            if (minDl > 0.0) maxDl / minDl else null
        } else null

        val latSpread = if (latValues.size >= 2) {
            latValues.max() - latValues.min()
        } else null

        val hasDivergence = (dlRatio != null && dlRatio >= DIVERGENCE_DOWNLOAD_RATIO_THRESHOLD) ||
            (latSpread != null && latSpread >= DIVERGENCE_LATENCY_SPREAD_MS)

        val allPoor = (dlValues.size >= 2 && dlValues.all { it < POOR_DOWNLOAD_MBPS_THRESHOLD }) ||
            (latValues.size >= 2 && latValues.all { it >= POOR_LATENCY_MS_THRESHOLD })

        val verdict = when {
            hasDivergence -> {
                notes += "Significant performance divergence across endpoints suggests remote path, peering, or endpoint-specific bias rather than local radio failure."
                MultiEndpointVerdict.REMOTE_PATH_OR_ENDPOINT_BIAS
            }
            allPoor -> {
                notes += "Degraded performance across all independent endpoints corroborates a local access-network or ISP bottleneck."
                MultiEndpointVerdict.ACCESS_NETWORK_OR_LOCAL_BOTTLENECK
            }
            else -> {
                notes += "Measurements are consistent across ${summaries.size} independent endpoints."
                MultiEndpointVerdict.CONSISTENT_ACROSS_ENDPOINTS
            }
        }

        val confidence = when {
            protocols.size > 1 || versions.size > 1 -> ConfidenceBand.MEDIUM
            summaries.size >= 3 && dlValues.size >= 3 && latValues.size >= 3 -> ConfidenceBand.HIGH
            dlValues.size >= 2 && latValues.size >= 2 -> ConfidenceBand.MEDIUM
            else -> ConfidenceBand.LOW
        }

        return MultiEndpointComparisonResult(
            sessionId = sessionId,
            verdict = verdict,
            confidence = confidence,
            endpoints = summaries,
            downloadRatioMaxToMin = dlRatio,
            latencySpreadMs = latSpread,
            notes = notes
        )
    }
}
