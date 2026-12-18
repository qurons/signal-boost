package ai.signalboost.measurement

import kotlinx.serialization.Serializable

/**
 * Controlled regional measurement endpoint metadata (SignalDoc/11_MEASUREMENT_METHODOLOGY.md Sec 8).
 *
 * Measurements always record endpoint ID, region, and protocol so single-endpoint and
 * second-endpoint retests (`RETEST_SECOND_ENDPOINT`) can be compared transparently.
 */
@Serializable
data class MeasurementEndpoint(
    val endpointId: String,
    val region: String,
    val protocol: String = "HTTPS",
    val baseUrl: String,
    val healthy: Boolean = true
) {
    init {
        require(endpointId.isNotBlank()) { "endpointId must not be blank" }
        require(region.isNotBlank()) { "region must not be blank" }
        require(protocol.isNotBlank()) { "protocol must not be blank" }
        require(baseUrl.isNotBlank()) { "baseUrl must not be blank" }
    }

    private fun normalizedBaseUrl(): String = baseUrl.trimEnd('/')

    fun healthUrl(): String = "${normalizedBaseUrl()}/health"

    fun rttUrl(): String = "${normalizedBaseUrl()}/probe/rtt"

    fun downloadUrl(bytes: Long): String = "${normalizedBaseUrl()}/probe/download?bytes=$bytes"

    fun uploadUrl(): String = "${normalizedBaseUrl()}/probe/upload"
}

/**
 * Registry of geographically distributed controlled measurement endpoints with health filtering
 * and explicit secondary endpoint lookup for `RETEST_SECOND_ENDPOINT`.
 */
class MeasurementEndpointRegistry(
    private val endpoints: List<MeasurementEndpoint> = DEFAULT_ENDPOINTS
) {
    companion object {
        val DEFAULT_ENDPOINTS: List<MeasurementEndpoint> = listOf(
            MeasurementEndpoint(
                endpointId = "ep-uz-tashkent-01",
                region = "uz-central",
                protocol = "HTTPS",
                baseUrl = "https://perf-uz-1.signalboost.ai",
                healthy = true
            ),
            MeasurementEndpoint(
                endpointId = "ep-eu-frankfurt-01",
                region = "eu-central",
                protocol = "HTTPS",
                baseUrl = "https://perf-eu-1.signalboost.ai",
                healthy = true
            ),
            MeasurementEndpoint(
                endpointId = "ep-ap-singapore-01",
                region = "ap-southeast",
                protocol = "HTTPS",
                baseUrl = "https://perf-sg-1.signalboost.ai",
                healthy = true
            )
        )

        fun default(): MeasurementEndpointRegistry = MeasurementEndpointRegistry(DEFAULT_ENDPOINTS)
    }

    fun allEndpoints(): List<MeasurementEndpoint> = endpoints.toList()

    fun healthyEndpoints(): List<MeasurementEndpoint> = endpoints.filter { it.healthy }

    fun findById(endpointId: String): MeasurementEndpoint? =
        endpoints.firstOrNull { it.endpointId == endpointId }

    /**
     * Selects the primary healthy endpoint, preferring [preferredRegion] if provided and healthy.
     */
    fun selectPrimary(preferredRegion: String? = null): MeasurementEndpoint? {
        val healthy = healthyEndpoints()
        if (healthy.isEmpty()) return null
        if (!preferredRegion.isNullOrBlank()) {
            healthy.firstOrNull { it.region.equals(preferredRegion, ignoreCase = true) }
                ?.let { return it }
        }
        return healthy.first()
    }

    /**
     * Explicit secondary endpoint lookup for `RETEST_SECOND_ENDPOINT` diagnostics.
     * Prefers a healthy endpoint in a different region than [excludeEndpointId] when available,
     * falling back to any other healthy endpoint with a distinct ID.
     */
    fun selectSecondary(
        excludeEndpointId: String,
        preferDifferentRegion: Boolean = true
    ): MeasurementEndpoint? {
        val candidates = healthyEndpoints().filter { it.endpointId != excludeEndpointId }
        if (candidates.isEmpty()) return null

        if (preferDifferentRegion) {
            val excludedRegion = findById(excludeEndpointId)?.region
            if (excludedRegion != null) {
                candidates.firstOrNull { !it.region.equals(excludedRegion, ignoreCase = true) }
                    ?.let { return it }
            }
        }
        return candidates.first()
    }

    /**
     * Returns a new registry with the specified endpoint's health status updated.
     */
    fun withHealth(endpointId: String, healthy: Boolean): MeasurementEndpointRegistry {
        val updated = endpoints.map { endpoint ->
            if (endpoint.endpointId == endpointId) endpoint.copy(healthy = healthy) else endpoint
        }
        return MeasurementEndpointRegistry(updated)
    }
}
