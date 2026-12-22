package ai.signalboost.backend.crowd

import ai.signalboost.consent.LocationPrivacyGuard
import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.RadioTechnology
import kotlinx.serialization.Serializable

/**
 * Minimized, consented crowd contribution (`SignalDoc/12_CROWD_GEO_INTELLIGENCE.md` Sec 3).
 *
 * Intentionally excludes exact GPS coordinates, routes, and stable hardware identifiers.
 * [sessionId] and [contributorBucketHash] are used strictly for internal deduplication and
 * k-anonymity / dominance checks and are NEVER projected into [PublicCrowdTile].
 */
@Serializable
data class CrowdContribution(
    val sessionId: String,
    val contributorBucketHash: String,
    val coarseCellId: String,
    val timeBucket: String,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology? = null,
    val operatorCode: String? = null,
    val deviceFamily: String,
    val downloadBps: Long? = null,
    val uploadBps: Long? = null,
    val latencyMs: Double? = null,
    val methodVersion: String = "perf-1.0.0",
    val consentGranted: Boolean
) {
    init {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        require(contributorBucketHash.isNotBlank()) { "contributorBucketHash must not be blank" }
        require(coarseCellId.isNotBlank()) { "coarseCellId must not be blank" }
        require(timeBucket.isNotBlank()) { "timeBucket must not be blank" }
        require(deviceFamily.isNotBlank()) { "deviceFamily must not be blank" }
    }
}

/**
 * Configurable cohort suppression policy (`FR-CROWD-003`, `SignalDoc/12_CROWD_GEO_INTELLIGENCE.md` Sec 6).
 */
data class CrowdSuppressionPolicy(
    val minDistinctContributors: Int = 5,
    val minIndependentSessions: Int = 10,
    val maxSingleContributorShare: Double = 0.40,
    val minDistinctDeviceFamilies: Int = 2
) {
    init {
        require(minDistinctContributors >= 2) { "minDistinctContributors must be >= 2" }
        require(minIndependentSessions >= minDistinctContributors) {
            "minIndependentSessions must be >= minDistinctContributors"
        }
        require(maxSingleContributorShare in 0.05..1.0) {
            "maxSingleContributorShare must be in [0.05, 1.0]"
        }
        require(minDistinctDeviceFamilies >= 1) { "minDistinctDeviceFamilies must be >= 1" }
    }
}

/**
 * Privacy-safe public read model (`FR-CROWD-005`).
 *
 * Contains NO session IDs, NO contributor identifiers, NO exact coordinates, NO routes,
 * and NO exact raw counts (only [sampleCountBand]).
 */
@Serializable
data class PublicCrowdTile(
    val coarseCellId: String,
    val timeBucket: String,
    val transport: NetworkTransport,
    val operatorCode: String? = null,
    val sampleCountBand: String,
    val medianDownloadMbps: Double? = null,
    val p25DownloadMbps: Double? = null,
    val p75DownloadMbps: Double? = null,
    val medianUploadMbps: Double? = null,
    val medianLatencyMs: Double? = null,
    val methodVersion: String,
    val confidenceBand: ConfidenceBand
)

enum class SuppressionReason {
    INSUFFICIENT_CONTRIBUTORS,
    INSUFFICIENT_SESSIONS,
    SINGLE_CONTRIBUTOR_DOMINANCE,
    INSUFFICIENT_DEVICE_DIVERSITY
}

data class CrowdAggregationResult(
    val publicTiles: List<PublicCrowdTile>,
    val suppressedCohortCount: Int,
    val suppressionReasons: Map<SuppressionReason, Int>,
    val rejectedNonConsentedCount: Int,
    val rejectedInvalidLocationCount: Int = 0
)

/**
 * V2 spatial aggregation and cohort suppression engine (`FR-CROWD-002`, `FR-CROWD-003`, `FR-CROWD-005`).
 *
 * Activation in production remains gated behind V2 Privacy Gate approval and
 * `signalboost.crowd.upload-enabled=true` (`ADR-005`).
 */
class CrowdAggregationEngine(
    private val policy: CrowdSuppressionPolicy = CrowdSuppressionPolicy()
) {
    private data class CohortKey(
        val coarseCellId: String,
        val timeBucket: String,
        val transport: NetworkTransport,
        val operatorCode: String?,
        val methodVersion: String
    )

    fun aggregate(contributions: List<CrowdContribution>): CrowdAggregationResult {
        var rejectedNonConsented = 0
        var rejectedInvalidLocation = 0
        val consentedUniqueSessions = linkedMapOf<String, CrowdContribution>()
        for (item in contributions) {
            if (!item.consentGranted) {
                rejectedNonConsented++
                continue
            }
            if (!LocationPrivacyGuard.isValidCoarseCellId(item.coarseCellId)) {
                rejectedInvalidLocation++
                continue
            }
            // Deduplicate by sessionId so repeated uploads from the same session cannot inflate counts
            consentedUniqueSessions.putIfAbsent(item.sessionId, item)
        }

        val cohorts = consentedUniqueSessions.values.groupBy {
            CohortKey(
                coarseCellId = it.coarseCellId,
                timeBucket = it.timeBucket,
                transport = it.transport,
                operatorCode = it.operatorCode,
                methodVersion = it.methodVersion
            )
        }

        val publicTiles = mutableListOf<PublicCrowdTile>()
        var suppressedCount = 0
        val reasonCounts = linkedMapOf<SuppressionReason, Int>()

        for ((key, items) in cohorts) {
            val suppression = evaluateSuppression(items)
            if (suppression != null) {
                suppressedCount++
                reasonCounts[suppression] = (reasonCounts[suppression] ?: 0) + 1
                continue
            }

            val dlMbps = items.mapNotNull { it.downloadBps?.let { bps -> bps / 1_000_000.0 } }.sorted()
            val ulMbps = items.mapNotNull { it.uploadBps?.let { bps -> bps / 1_000_000.0 } }.sorted()
            val rttMs = items.mapNotNull { it.latencyMs }.sorted()

            val distinctContributors = items.mapTo(hashSetOf()) { it.contributorBucketHash }.size
            val confidence = when {
                items.size >= 25 && distinctContributors >= 10 -> ConfidenceBand.HIGH
                items.size >= 15 && distinctContributors >= 7 -> ConfidenceBand.MEDIUM
                else -> ConfidenceBand.LOW
            }

            publicTiles += PublicCrowdTile(
                coarseCellId = key.coarseCellId,
                timeBucket = key.timeBucket,
                transport = key.transport,
                operatorCode = key.operatorCode,
                sampleCountBand = toSampleCountBand(items.size),
                medianDownloadMbps = dlMbps.quantileOrNull(0.50),
                p25DownloadMbps = dlMbps.quantileOrNull(0.25),
                p75DownloadMbps = dlMbps.quantileOrNull(0.75),
                medianUploadMbps = ulMbps.quantileOrNull(0.50),
                medianLatencyMs = rttMs.quantileOrNull(0.50),
                methodVersion = key.methodVersion,
                confidenceBand = confidence
            )
        }

        return CrowdAggregationResult(
            publicTiles = publicTiles.sortedBy { "${it.coarseCellId}:${it.timeBucket}:${it.transport}" },
            suppressedCohortCount = suppressedCount,
            suppressionReasons = reasonCounts,
            rejectedNonConsentedCount = rejectedNonConsented,
            rejectedInvalidLocationCount = rejectedInvalidLocation
        )
    }

    private fun evaluateSuppression(items: List<CrowdContribution>): SuppressionReason? {
        if (items.size < policy.minIndependentSessions) {
            return SuppressionReason.INSUFFICIENT_SESSIONS
        }
        val contributorCounts = items.groupingBy { it.contributorBucketHash }.eachCount()
        if (contributorCounts.size < policy.minDistinctContributors) {
            return SuppressionReason.INSUFFICIENT_CONTRIBUTORS
        }
        val maxContributorSessions = contributorCounts.values.maxOrNull() ?: 0
        val maxShare = maxContributorSessions.toDouble() / items.size.toDouble()
        if (maxShare > policy.maxSingleContributorShare) {
            return SuppressionReason.SINGLE_CONTRIBUTOR_DOMINANCE
        }
        val distinctDevices = items.mapTo(hashSetOf()) { it.deviceFamily }.size
        if (distinctDevices < policy.minDistinctDeviceFamilies) {
            return SuppressionReason.INSUFFICIENT_DEVICE_DIVERSITY
        }
        return null
    }

    private fun toSampleCountBand(count: Int): String = when {
        count >= 100 -> "100+"
        count >= 50 -> "50-99"
        count >= 25 -> "25-49"
        else -> "10-24"
    }

    private fun List<Double>.quantileOrNull(q: Double): Double? {
        if (isEmpty()) return null
        if (size == 1) return first()
        val pos = q * (size - 1)
        val lower = pos.toInt()
        val upper = (lower + 1).coerceAtMost(lastIndex)
        val fraction = pos - lower
        return this[lower] + fraction * (this[upper] - this[lower])
    }
}
