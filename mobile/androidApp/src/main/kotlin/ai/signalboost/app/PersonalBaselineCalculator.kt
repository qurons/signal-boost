package ai.signalboost.app

import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.history.StoredSessionRecord

enum class BaselineComparisonStatus {
    ABOVE_BASELINE,
    NEAR_BASELINE,
    BELOW_BASELINE,
    INSUFFICIENT_HISTORY
}

/**
 * Local-only personal baseline comparison against the user's prior sessions on the same
 * transport (`WIFI` or `CELLULAR`). Never uploads location or substitutes missing metrics with 0.
 */
data class PersonalBaselineSummary(
    val transport: NetworkTransport,
    val sampleCount: Int,
    val minSamplesRequired: Int,
    val status: BaselineComparisonStatus,
    val medianDownloadMbps: Double? = null,
    val medianLatencyMs: Double? = null,
    val medianSignalDbm: Double? = null,
    val currentDownloadMbps: Double? = null,
    val currentLatencyMs: Double? = null,
    val currentSignalDbm: Double? = null,
    val downloadDeltaPct: Double? = null,
    val latencyDeltaMs: Double? = null,
    val signalDeltaDbm: Double? = null
)

/**
 * Pure Kotlin local personal baseline calculator (MVP P1 / D4).
 *
 * Filters local [StoredSessionRecord] history by the same [NetworkTransport] (`WIFI` or `CELLULAR`),
 * requires at least [DEFAULT_MIN_SAMPLES] (`3`) sessions before reporting baseline medians,
 * and classifies the current session as [BaselineComparisonStatus.ABOVE_BASELINE],
 * [BaselineComparisonStatus.NEAR_BASELINE], [BaselineComparisonStatus.BELOW_BASELINE],
 * or [BaselineComparisonStatus.INSUFFICIENT_HISTORY].
 */
object PersonalBaselineCalculator {

    const val DEFAULT_MIN_SAMPLES: Int = 3
    private const val DOWNLOAD_DELTA_THRESHOLD_PCT: Double = 15.0
    private const val LATENCY_DELTA_THRESHOLD_MS: Double = 20.0
    private const val SIGNAL_DELTA_THRESHOLD_DBM: Double = 5.0

    private val SUPPORTED_TRANSPORTS = setOf(NetworkTransport.WIFI, NetworkTransport.CELLULAR)

    fun compute(
        current: StoredSessionRecord,
        history: List<StoredSessionRecord>,
        minSamples: Int = DEFAULT_MIN_SAMPLES
    ): PersonalBaselineSummary {
        require(minSamples >= 1) { "minSamples must be >= 1" }

        val transport = current.session.transport
        val currentDownloadMbps = extractDownloadMbps(current)
        val currentLatencyMs = extractLatencyMs(current)
        val currentSignalDbm = extractSignalDbm(current, transport)

        if (transport !in SUPPORTED_TRANSPORTS) {
            return PersonalBaselineSummary(
                transport = transport,
                sampleCount = 0,
                minSamplesRequired = minSamples,
                status = BaselineComparisonStatus.INSUFFICIENT_HISTORY,
                currentDownloadMbps = currentDownloadMbps,
                currentLatencyMs = currentLatencyMs,
                currentSignalDbm = currentSignalDbm
            )
        }

        val sameTransportDistinct = history
            .filter { it.session.transport == transport }
            .distinctBy { it.session.sessionId }

        // Prefer strictly prior sessions when at least minSamples exist; otherwise allow
        // the full distinct same-transport history (including current if already saved)
        // so reaching 3 local sessions on a transport immediately unlocks the baseline.
        val priorOnly = sameTransportDistinct.filter { it.session.sessionId != current.session.sessionId }
        val baselinePool = if (priorOnly.size >= minSamples) priorOnly else sameTransportDistinct

        if (baselinePool.size < minSamples) {
            return PersonalBaselineSummary(
                transport = transport,
                sampleCount = baselinePool.size,
                minSamplesRequired = minSamples,
                status = BaselineComparisonStatus.INSUFFICIENT_HISTORY,
                currentDownloadMbps = currentDownloadMbps,
                currentLatencyMs = currentLatencyMs,
                currentSignalDbm = currentSignalDbm
            )
        }

        val medianDownloadMbps = computeMedian(baselinePool.mapNotNull { extractDownloadMbps(it) })
        val medianLatencyMs = computeMedian(baselinePool.mapNotNull { extractLatencyMs(it) })
        val medianSignalDbm = computeMedian(baselinePool.mapNotNull { extractSignalDbm(it, transport) })

        val downloadDeltaPct = if (currentDownloadMbps != null && medianDownloadMbps != null && medianDownloadMbps > 0.0) {
            ((currentDownloadMbps - medianDownloadMbps) / medianDownloadMbps) * 100.0
        } else {
            null
        }
        val latencyDeltaMs = if (currentLatencyMs != null && medianLatencyMs != null) {
            currentLatencyMs - medianLatencyMs
        } else {
            null
        }
        val signalDeltaDbm = if (currentSignalDbm != null && medianSignalDbm != null) {
            currentSignalDbm - medianSignalDbm
        } else {
            null
        }

        var comparableDimensions = 0
        var netScore = 0

        if (downloadDeltaPct != null) {
            comparableDimensions++
            when {
                downloadDeltaPct >= DOWNLOAD_DELTA_THRESHOLD_PCT -> netScore++
                downloadDeltaPct <= -DOWNLOAD_DELTA_THRESHOLD_PCT -> netScore--
            }
        }
        if (latencyDeltaMs != null) {
            comparableDimensions++
            when {
                latencyDeltaMs <= -LATENCY_DELTA_THRESHOLD_MS -> netScore++
                latencyDeltaMs >= LATENCY_DELTA_THRESHOLD_MS -> netScore--
            }
        }
        if (signalDeltaDbm != null) {
            comparableDimensions++
            when {
                signalDeltaDbm >= SIGNAL_DELTA_THRESHOLD_DBM -> netScore++
                signalDeltaDbm <= -SIGNAL_DELTA_THRESHOLD_DBM -> netScore--
            }
        }

        val status = when {
            comparableDimensions == 0 -> BaselineComparisonStatus.INSUFFICIENT_HISTORY
            netScore > 0 -> BaselineComparisonStatus.ABOVE_BASELINE
            netScore < 0 -> BaselineComparisonStatus.BELOW_BASELINE
            else -> BaselineComparisonStatus.NEAR_BASELINE
        }

        return PersonalBaselineSummary(
            transport = transport,
            sampleCount = baselinePool.size,
            minSamplesRequired = minSamples,
            status = status,
            medianDownloadMbps = medianDownloadMbps,
            medianLatencyMs = medianLatencyMs,
            medianSignalDbm = medianSignalDbm,
            currentDownloadMbps = currentDownloadMbps,
            currentLatencyMs = currentLatencyMs,
            currentSignalDbm = currentSignalDbm,
            downloadDeltaPct = downloadDeltaPct,
            latencyDeltaMs = latencyDeltaMs,
            signalDeltaDbm = signalDeltaDbm
        )
    }

    internal fun computeMedian(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }

    private fun extractDownloadMbps(record: StoredSessionRecord): Double? {
        val bps = record.session.measurements
            .lastOrNull { it.downloadBps != null && it.downloadBps!! > 0L }
            ?.downloadBps
            ?: return null
        return bps / 1_000_000.0
    }

    private fun extractLatencyMs(record: StoredSessionRecord): Double? =
        record.session.measurements
            .lastOrNull { it.latencyMs != null && it.latencyMs!! > 0.0 }
            ?.latencyMs

    private fun extractSignalDbm(record: StoredSessionRecord, transport: NetworkTransport): Double? {
        val snapshot = record.session.snapshots.lastOrNull() ?: return null
        val preferredCodes = when (transport) {
            NetworkTransport.WIFI -> listOf("WIFI_RSSI")
            NetworkTransport.CELLULAR -> listOf("NR_SS_RSRP", "LTE_RSRP")
            else -> emptyList()
        }
        for (code in preferredCodes) {
            val metric = snapshot.metrics.firstOrNull { it.code == code && it.isFreshValidNumeric() }
            if (metric?.numericValue != null) {
                return metric.numericValue
            }
        }
        return null
    }
}
