package ai.signalboost.contracts

import kotlinx.serialization.Serializable

/**
 * Canonical cross-platform measurement contracts (KMP-ready, zero platform imports).
 * Sources:
 *  - SignalDoc/04_NETWORK_DOMAIN_SPEC.md
 *  - SignalDoc/08_SDD_DATA_MODEL.md
 *  - backend/openapi/openapi.yaml
 */

const val PLATFORM_UNAVAILABLE_INT: Int = Int.MAX_VALUE
const val DEFAULT_STALE_THRESHOLD_MS: Long = 15_000L

@Serializable
enum class Platform { ANDROID, IOS }

@Serializable
enum class LocaleCode(val tag: String) {
    EN("en"),
    UZ("uz"),
    RU("ru");

    companion object {
        fun fromTag(tag: String?): LocaleCode = when (tag?.lowercase()?.take(2)) {
            "uz" -> UZ
            "ru" -> RU
            else -> EN
        }
    }
}

@Serializable
enum class NetworkTransport {
    CELLULAR, WIFI, ETHERNET, VPN, OTHER, NONE, UNKNOWN
}

@Serializable
enum class RadioTechnology {
    GSM, UMTS, LTE, NR_NSA, NR_SA, NR, OTHER, UNKNOWN
}

@Serializable
enum class AvailabilityStatus {
    AVAILABLE,
    PERMISSION_REQUIRED,
    OS_RESTRICTED,
    DEVICE_UNSUPPORTED,
    TEMPORARILY_UNAVAILABLE,
    NOT_APPLICABLE
}

@Serializable
enum class QualityFlag {
    VALID,
    PARTIAL,
    CANCELLED,
    TIMEOUT,
    ENDPOINT_UNHEALTHY,
    NETWORK_CHANGED,
    TRANSPORT_CHANGED,
    LOW_SAMPLE_COUNT,
    STALE_RADIO,
    OUT_OF_RANGE,
    NOISY,
    DEVICE_REPORTED,
    DERIVED,
    ESTIMATED
}

@Serializable
enum class ConfidenceBand { LOW, MEDIUM, HIGH }

@Serializable
enum class Severity { INFO, LOW, MEDIUM, HIGH, CRITICAL }

@Serializable
enum class OverallStatus { GOOD, DEGRADED, POOR, PARTIAL, INSUFFICIENT_EVIDENCE }

@Serializable
enum class MeasurementStatus { COMPLETED, PARTIAL, CANCELLED, FAILED, TIMEOUT }

@Serializable
enum class HypothesisCode {
    RADIO_POWER_LIMITATION,
    RADIO_QUALITY_LIMITATION,
    WIFI_LINK_LIMITATION,
    ACCESS_NETWORK_UNAVAILABLE,
    DNS_RESOLUTION_DELAY,
    HIGH_RTT,
    HIGH_JITTER,
    OBSERVED_PACKET_LOSS,
    LOW_THROUGHPUT,
    ENDPOINT_LIMITATION_POSSIBLE,
    TRANSPORT_PATH_LIMITATION_POSSIBLE,
    DEVICE_OR_OS_LIMITATION,
    INSUFFICIENT_EVIDENCE
}

/**
 * Programmatically enforced action allowlist (`actions-1.0.0`).
 * LLM output MUST NOT emit any action code outside this enum.
 */
@Serializable
enum class ActionCode {
    RETEST_SAME_NETWORK,
    RETEST_SECOND_ENDPOINT,
    MOVE_NEAR_WINDOW_OR_OUTDOORS,
    MOVE_CLOSER_TO_ROUTER,
    TRY_5GHZ_OR_24GHZ_BAND,
    SWITCH_TO_WIFI_IF_AVAILABLE,
    COMPARE_WITH_CELLULAR,
    CHECK_AIRPLANE_AND_SIM,
    TOGGLE_MOBILE_DATA,
    COMPLETE_CAPTIVE_PORTAL_LOGIN,
    CHECK_PRIVATE_DNS_OR_VPN,
    REVIEW_OPTIONAL_PERMISSIONS;

    companion object {
        fun fromCodeOrNull(code: String): ActionCode? = entries.firstOrNull { it.name == code }
    }
}

@Serializable
data class MetricValue(
    val metricId: String,
    val code: String,
    val rawValue: String? = null,
    val numericValue: Double? = null,
    val unit: String? = null,
    val source: String,
    val observedAtIso: String? = null,
    val collectedAtIso: String,
    val availability: AvailabilityStatus,
    val limitationReason: String? = null,
    val quality: Set<QualityFlag> = emptySet()
) {
    fun isFreshValidNumeric(): Boolean =
        availability == AvailabilityStatus.AVAILABLE &&
            numericValue != null &&
            !quality.contains(QualityFlag.STALE_RADIO) &&
            !quality.contains(QualityFlag.OUT_OF_RANGE)
}

@Serializable
data class CapabilityItem(
    val capabilityCode: String,
    val availability: AvailabilityStatus,
    val humanReadableReason: String
)

@Serializable
data class DeviceNetworkCapabilities(
    val capabilityProfileVersion: String,
    val platform: Platform,
    val sdkInt: Int,
    val deviceFamily: String,
    val hasTelephonyFeature: Boolean,
    val hasWifiFeature: Boolean,
    val hasReadPhoneStatePermission: Boolean,
    val hasFineLocationPermission: Boolean,
    val items: List<CapabilityItem> = emptyList()
)

@Serializable
data class NetworkSnapshot(
    val snapshotId: String,
    val sessionId: String,
    val platform: Platform,
    val capturedAtIso: String,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology? = null,
    val internetValidated: Boolean? = null,
    val captivePortalDetected: Boolean? = null,
    val capabilityProfileVersion: String,
    val metrics: List<MetricValue>,
    val qualityFlags: Set<QualityFlag> = emptySet()
)

@Serializable
data class PerformanceMeasurement(
    val measurementId: String,
    val sessionId: String,
    val testMethodVersion: String = "perf-1.0.0",
    val endpointId: String,
    val endpointRegion: String,
    val protocol: String = "HTTPS",
    val startedAtIso: String,
    val completedAtIso: String,
    val downloadBps: Long? = null,
    val uploadBps: Long? = null,
    val latencyMs: Double? = null,
    val latencySampleCount: Int = 0,
    val jitterMs: Double? = null,
    val jitterMethod: String? = null,
    val packetLossRatio: Double? = null,
    val packetLossMethod: String? = null,
    val dnsDurationMs: Double? = null,
    val dnsResolverPath: String? = null,
    val bytesDownloaded: Long = 0L,
    val bytesUploaded: Long = 0L,
    val status: MeasurementStatus,
    val qualityFlags: Set<QualityFlag> = emptySet()
)
