package ai.signalboost.app.platform

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.measurement.ActiveTransportProvider
import ai.signalboost.measurement.JvmHttpProbeTransport
import ai.signalboost.measurement.MeasurementConfig
import ai.signalboost.measurement.MeasurementEndpoint
import ai.signalboost.measurement.MeasurementEndpointRegistry
import ai.signalboost.measurement.MeasurementPlan
import ai.signalboost.measurement.MeasurementStage
import ai.signalboost.measurement.NetworkProbeTransport
import ai.signalboost.measurement.PerformanceMeasurementEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.Locale
import java.util.UUID

/**
 * Bridges `:mobile:measurement`'s [PerformanceMeasurementEngine], [MeasurementEndpointRegistry],
 * and [JvmHttpProbeTransport] into [PerformanceProbeRunner].
 *
 * Supports:
 * - Primary endpoint and explicit secondary endpoint lookup (`RETEST_SECOND_ENDPOINT`).
 * - Optional configurable custom/local backend base URL (e.g. `http://10.0.2.2:8080` for emulator
 *   testing against local `/probe/` routes).
 * - Honest pre-test data usage disclosure from [MeasurementConfig.estimateDataUsageRangeMb] (FR-PERF-007).
 * - Cooperative coroutine cancellation and mid-test `TRANSPORT_CHANGED` handover detection (FR-PERF-008).
 */
class MeasurementEngineRunner(
    private val transportProvider: () -> NetworkTransport,
    private val backendBaseUrlProvider: () -> String? = { null },
    private val config: MeasurementConfig = MeasurementConfig.LIGHTWEIGHT,
    private val preferredRegion: String? = null,
    private val defaultRegistry: MeasurementEndpointRegistry = MeasurementEndpointRegistry.default(),
    private val probeTransport: NetworkProbeTransport = JvmHttpProbeTransport(
        connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs = DEFAULT_READ_TIMEOUT_MS
    ),
    private val clock: () -> Instant = { Instant.now() },
    private val idGenerator: () -> String = { "perf-${UUID.randomUUID().toString().take(8)}" }
) : PerformanceProbeRunner {

    companion object {
        const val CUSTOM_ENDPOINT_ID = "ep-custom-backend-01"
        const val CUSTOM_ENDPOINT_REGION = "custom-backend"
        private const val DEFAULT_CONNECT_TIMEOUT_MS = 4_000
        private const val DEFAULT_READ_TIMEOUT_MS = 6_000

        fun formatDataUsageRange(rangeMb: ClosedFloatingPointRange<Double>): String =
            String.format(Locale.US, "~%.1f–%.1f MB", rangeMb.start, rangeMb.endInclusive)

        internal fun normalizeCustomBaseUrl(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val lower = trimmed.lowercase(Locale.US)
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
            return trimmed.trimEnd('/')
        }
    }

    private val engine: PerformanceMeasurementEngine = PerformanceMeasurementEngine(
        transport = probeTransport,
        activeTransportProvider = ActiveTransportProvider { transportProvider() },
        clock = clock,
        idGenerator = idGenerator
    )

    override val estimatedDataUsageRangeMb: ClosedFloatingPointRange<Double>
        get() = config.estimateDataUsageRangeMb()

    override val estimatedDataUsageLabel: String
        get() = formatDataUsageRange(estimatedDataUsageRangeMb)

    /**
     * Resolves the effective [MeasurementEndpointRegistry], prepending the configured
     * custom/local backend endpoint when present so regional endpoints remain available
     * as secondary failover/retest targets.
     */
    fun resolveRegistry(): MeasurementEndpointRegistry {
        val customUrl = normalizeCustomBaseUrl(backendBaseUrlProvider()) ?: return defaultRegistry
        val protocol = if (customUrl.startsWith("https://", ignoreCase = true)) "HTTPS" else "HTTP"
        val customEndpoint = MeasurementEndpoint(
            endpointId = CUSTOM_ENDPOINT_ID,
            region = CUSTOM_ENDPOINT_REGION,
            protocol = protocol,
            baseUrl = customUrl,
            healthy = true
        )
        val merged = listOf(customEndpoint) +
            defaultRegistry.allEndpoints().filterNot { it.endpointId == CUSTOM_ENDPOINT_ID }
        return MeasurementEndpointRegistry(merged)
    }

    /**
     * Builds the immutable pre-test [MeasurementPlan] for either primary or explicit
     * secondary endpoint selection (`RETEST_SECOND_ENDPOINT`).
     */
    fun buildPlan(excludeEndpointId: String? = null): MeasurementPlan? {
        val registry = resolveRegistry()
        val endpoint = if (!excludeEndpointId.isNullOrBlank()) {
            registry.selectSecondary(
                excludeEndpointId = excludeEndpointId,
                preferDifferentRegion = true
            ) ?: registry.selectPrimary(preferredRegion = preferredRegion)
        } else {
            registry.selectPrimary(preferredRegion = preferredRegion)
        } ?: return null

        return MeasurementPlan(endpoint = endpoint, config = config)
    }

    override suspend fun measure(
        sessionId: String,
        excludeEndpointId: String?,
        onStep: (ProbeStep) -> Unit
    ): PerformanceMeasurement = withContext(Dispatchers.IO) {
        val plan = buildPlan(excludeEndpointId = excludeEndpointId)
        if (plan == null) {
            val nowIso = clock().toString()
            return@withContext PerformanceMeasurement(
                measurementId = idGenerator(),
                sessionId = sessionId,
                testMethodVersion = PerformanceMeasurementEngine.TEST_METHOD_VERSION,
                endpointId = "none-healthy",
                endpointRegion = "unknown",
                protocol = "HTTPS",
                startedAtIso = nowIso,
                completedAtIso = nowIso,
                status = MeasurementStatus.FAILED,
                qualityFlags = setOf(QualityFlag.ENDPOINT_UNHEALTHY)
            )
        }

        var lastReportedStep: ProbeStep? = null
        engine.runMeasurement(
            sessionId = sessionId,
            endpoint = plan.endpoint,
            config = plan.config,
            onProgress = { progress ->
                val step = mapStageToStep(progress.stage)
                if (step != null && step != lastReportedStep) {
                    lastReportedStep = step
                    onStep(step)
                }
            }
        )
    }

    private fun mapStageToStep(stage: MeasurementStage): ProbeStep? = when (stage) {
        MeasurementStage.DNS -> ProbeStep.MEASURING_DNS
        MeasurementStage.RTT -> ProbeStep.MEASURING_LATENCY
        MeasurementStage.DOWNLOAD -> ProbeStep.MEASURING_THROUGHPUT
        MeasurementStage.UPLOAD -> ProbeStep.MEASURING_UPLOAD
        MeasurementStage.COMPLETED,
        MeasurementStage.CANCELLED,
        MeasurementStage.FAILED -> null
    }
}
