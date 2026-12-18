package ai.signalboost.contracts

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * Pure Kotlin canonical measurement contracts (zero Android/iOS framework imports).
 * Sources:
 *  - SignalDoc/04_NETWORK_DOMAIN_SPEC.md (Section 6)
 *  - SignalDoc/05_ANDROID_PLATFORM_SPEC.md (Section 7)
 *  - SignalDoc/08_SDD_DATA_MODEL.md (Section 2)
 */

@Serializable
enum class Platform {
    ANDROID,
    IOS
}

@Serializable
enum class NetworkTransport {
    CELLULAR,
    WIFI,
    ETHERNET,
    VPN,
    OTHER,
    NONE,
    UNKNOWN
}

@Serializable
enum class RadioTechnology {
    GSM,
    UMTS,
    LTE,
    NR_NSA,
    NR_SA,
    NR,
    OTHER,
    UNKNOWN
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
data class MetricValue(
    val metricId: String,
    val code: String,
    val rawValue: String?,
    val numericValue: Double?,
    val unit: String?,
    val source: String,
    val observedAtIso: String?,
    val collectedAtIso: String,
    val availability: AvailabilityStatus,
    val limitationReason: String? = null,
    val quality: Set<QualityFlag> = emptySet()
)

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
    val items: List<CapabilityItem>
)

@Serializable
data class ConnectivitySnapshot(
    val capturedAtIso: String,
    val activeTransport: NetworkTransport,
    val hasInternetCapability: Boolean,
    val internetValidated: Boolean,
    val captivePortalDetected: Boolean,
    val dnsServerCount: Int,
    val isAirplaneModeOn: Boolean,
    val qualityFlags: Set<QualityFlag> = emptySet()
)

@Serializable
data class CellularSnapshot(
    val capturedAtIso: String,
    val subscriptionId: Int?,
    val simState: String,
    val radioTechnology: RadioTechnology,
    val servingCellFound: Boolean,
    val neighborCellCount: Int,
    val metrics: List<MetricValue>,
    val qualityFlags: Set<QualityFlag> = emptySet()
)

@Serializable
data class CapabilityProbeReport(
    val probeReportVersion: String = "g0-probe-1.0.0",
    val generatedAtIso: String,
    val capabilities: DeviceNetworkCapabilities,
    val connectivity: ConnectivitySnapshot,
    val activeSubscriptionIds: List<Int>,
    val cellularSnapshots: List<CellularSnapshot>,
    val notes: List<String> = emptyList()
)

/**
 * Canonical Android adapter boundary (SignalDoc/05_ANDROID_PLATFORM_SPEC.md Sec 7).
 */
interface AndroidNetworkDataSource {
    suspend fun getCapabilities(): DeviceNetworkCapabilities
    suspend fun captureCellularSnapshot(subscriptionId: Int?): CellularSnapshot
    fun observeConnectivity(): Flow<ConnectivitySnapshot>
}
