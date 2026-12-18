package ai.signalboost.contracts

import kotlinx.coroutines.flow.Flow
import java.time.Instant

/**
 * Platform-independent raw structures returned by thin native gateways
 * and normalized by [CapabilityProbeEngine].
 */

const val PLATFORM_UNAVAILABLE_INT: Int = Int.MAX_VALUE
const val DEFAULT_STALE_THRESHOLD_MS: Long = 15_000L

data class RawDeviceEnvironment(
    val sdkInt: Int,
    val deviceFamily: String,
    val hasTelephonyFeature: Boolean,
    val hasWifiFeature: Boolean
)

data class RawPermissionState(
    val readPhoneStateGranted: Boolean,
    val fineLocationGranted: Boolean
)

data class RawConnectivityState(
    val activeTransport: NetworkTransport,
    val hasInternetCapability: Boolean,
    val internetValidated: Boolean,
    val captivePortalDetected: Boolean,
    val dnsServerCount: Int,
    val isAirplaneModeOn: Boolean
)

data class RawCellObservation(
    val radioTechnology: RadioTechnology,
    val isRegistered: Boolean,
    val observedAgeMillis: Long?,
    // LTE fields (Int.MAX_VALUE or null means unavailable)
    val lteRsrpDbm: Int? = null,
    val lteRsrqDb: Int? = null,
    val lteRssiDbm: Int? = null,
    val lteRssnrDb: Int? = null,
    val lteCqi: Int? = null,
    val lteTimingAdvance: Int? = null,
    // NR fields (Int.MAX_VALUE or null means unavailable)
    val nrSsRsrpDbm: Int? = null,
    val nrSsRsrqDb: Int? = null,
    val nrSsSinrDb: Int? = null
)

sealed interface CellQueryResult {
    data class Success(val cells: List<RawCellObservation>) : CellQueryResult
    data class PermissionDenied(val detail: String) : CellQueryResult
    data class Unsupported(val detail: String) : CellQueryResult
    data class Error(val detail: String) : CellQueryResult
}

interface SystemTelephonyGateway {
    fun getDeviceEnvironment(): RawDeviceEnvironment
    fun getPermissionState(): RawPermissionState
    fun getActiveSubscriptionIds(): List<Int>
    fun getSimState(subscriptionId: Int?): String
    fun getDataNetworkType(subscriptionId: Int?): RadioTechnology
    fun queryAllCellInfo(subscriptionId: Int?): CellQueryResult
}

interface SystemConnectivityGateway {
    fun readConnectivity(): RawConnectivityState
    fun observeConnectivity(): Flow<RawConnectivityState>
}

fun interface ClockProvider {
    fun nowMillis(): Long
}

class CapabilityProbeEngine(
    private val telephonyGateway: SystemTelephonyGateway,
    private val connectivityGateway: SystemConnectivityGateway,
    private val clock: ClockProvider = ClockProvider { System.currentTimeMillis() },
    private val staleThresholdMs: Long = DEFAULT_STALE_THRESHOLD_MS
) : AndroidNetworkDataSource {

    companion object {
        const val CAPABILITY_PROFILE_VERSION = "android-probe-v1"
    }

    override suspend fun getCapabilities(): DeviceNetworkCapabilities {
        val env = telephonyGateway.getDeviceEnvironment()
        val perms = telephonyGateway.getPermissionState()

        val items = buildList {
            add(
                CapabilityItem(
                    capabilityCode = "CONNECTIVITY_STATE",
                    availability = AvailabilityStatus.AVAILABLE,
                    humanReadableReason = "ConnectivityManager public network state is available without sensitive runtime permissions."
                )
            )
            add(
                CapabilityItem(
                    capabilityCode = "TELEPHONY_HARDWARE",
                    availability = if (env.hasTelephonyFeature) AvailabilityStatus.AVAILABLE else AvailabilityStatus.DEVICE_UNSUPPORTED,
                    humanReadableReason = if (env.hasTelephonyFeature) {
                        "Device reports cellular telephony hardware."
                    } else {
                        "Device does not declare cellular telephony hardware."
                    }
                )
            )
            add(
                CapabilityItem(
                    capabilityCode = "CELL_INFO_LTE_METRICS",
                    availability = when {
                        !env.hasTelephonyFeature -> AvailabilityStatus.DEVICE_UNSUPPORTED
                        !perms.fineLocationGranted -> AvailabilityStatus.PERMISSION_REQUIRED
                        else -> AvailabilityStatus.AVAILABLE
                    },
                    humanReadableReason = when {
                        !env.hasTelephonyFeature -> "Cellular hardware unsupported."
                        !perms.fineLocationGranted -> "Android requires ACCESS_FINE_LOCATION to read detailed CellInfo LTE metrics."
                        else -> "Public CellSignalStrengthLte API accessible; individual OEM fields may still return UNAVAILABLE."
                    }
                )
            )
            add(
                CapabilityItem(
                    capabilityCode = "CELL_INFO_NR_METRICS",
                    availability = when {
                        !env.hasTelephonyFeature -> AvailabilityStatus.DEVICE_UNSUPPORTED
                        env.sdkInt < 29 -> AvailabilityStatus.OS_RESTRICTED
                        !perms.fineLocationGranted -> AvailabilityStatus.PERMISSION_REQUIRED
                        else -> AvailabilityStatus.AVAILABLE
                    },
                    humanReadableReason = when {
                        !env.hasTelephonyFeature -> "Cellular hardware unsupported."
                        env.sdkInt < 29 -> "CellSignalStrengthNr requires Android 10 (API 29) or higher."
                        !perms.fineLocationGranted -> "Android requires ACCESS_FINE_LOCATION to read detailed CellInfo NR metrics."
                        else -> "Public CellSignalStrengthNr API accessible on API ${env.sdkInt}; availability still varies by OEM/modem."
                    }
                )
            )
            add(
                CapabilityItem(
                    capabilityCode = "DUAL_SIM_SUBSCRIPTIONS",
                    availability = when {
                        !env.hasTelephonyFeature -> AvailabilityStatus.DEVICE_UNSUPPORTED
                        !perms.readPhoneStateGranted -> AvailabilityStatus.PERMISSION_REQUIRED
                        else -> AvailabilityStatus.AVAILABLE
                    },
                    humanReadableReason = when {
                        !env.hasTelephonyFeature -> "Cellular hardware unsupported."
                        !perms.readPhoneStateGranted -> "READ_PHONE_STATE is required to enumerate active SIM subscriptions."
                        else -> "SubscriptionManager active subscription list accessible."
                    }
                )
            )
        }

        return DeviceNetworkCapabilities(
            capabilityProfileVersion = CAPABILITY_PROFILE_VERSION,
            platform = Platform.ANDROID,
            sdkInt = env.sdkInt,
            deviceFamily = env.deviceFamily,
            hasTelephonyFeature = env.hasTelephonyFeature,
            hasWifiFeature = env.hasWifiFeature,
            hasReadPhoneStatePermission = perms.readPhoneStateGranted,
            hasFineLocationPermission = perms.fineLocationGranted,
            items = items
        )
    }

    fun captureConnectivitySnapshot(): ConnectivitySnapshot {
        val raw = connectivityGateway.readConnectivity()
        val nowIso = Instant.ofEpochMilli(clock.nowMillis()).toString()
        val flags = buildSet {
            if (raw.activeTransport == NetworkTransport.NONE || raw.isAirplaneModeOn) {
                add(QualityFlag.PARTIAL)
            } else {
                add(QualityFlag.VALID)
            }
        }
        return ConnectivitySnapshot(
            capturedAtIso = nowIso,
            activeTransport = if (raw.isAirplaneModeOn && raw.activeTransport == NetworkTransport.NONE) {
                NetworkTransport.NONE
            } else {
                raw.activeTransport
            },
            hasInternetCapability = raw.hasInternetCapability,
            internetValidated = raw.internetValidated,
            captivePortalDetected = raw.captivePortalDetected,
            dnsServerCount = raw.dnsServerCount,
            isAirplaneModeOn = raw.isAirplaneModeOn,
            qualityFlags = flags
        )
    }

    override fun observeConnectivity(): Flow<ConnectivitySnapshot> {
        // Lightweight mapping delegate for reactive connectivity changes
        return kotlinx.coroutines.flow.flow {
            connectivityGateway.observeConnectivity().collect { raw ->
                val nowIso = Instant.ofEpochMilli(clock.nowMillis()).toString()
                emit(
                    ConnectivitySnapshot(
                        capturedAtIso = nowIso,
                        activeTransport = raw.activeTransport,
                        hasInternetCapability = raw.hasInternetCapability,
                        internetValidated = raw.internetValidated,
                        captivePortalDetected = raw.captivePortalDetected,
                        dnsServerCount = raw.dnsServerCount,
                        isAirplaneModeOn = raw.isAirplaneModeOn,
                        qualityFlags = setOf(QualityFlag.VALID)
                    )
                )
            }
        }
    }

    override suspend fun captureCellularSnapshot(subscriptionId: Int?): CellularSnapshot {
        val nowMs = clock.nowMillis()
        val nowIso = Instant.ofEpochMilli(nowMs).toString()
        val simState = telephonyGateway.getSimState(subscriptionId)
        val reportedRat = telephonyGateway.getDataNetworkType(subscriptionId)

        if (simState == "ABSENT") {
            return CellularSnapshot(
                capturedAtIso = nowIso,
                subscriptionId = subscriptionId,
                simState = simState,
                radioTechnology = RadioTechnology.UNKNOWN,
                servingCellFound = false,
                neighborCellCount = 0,
                metrics = listOf(
                    unavailableMetric(
                        id = "cell-sim-absent",
                        code = "CELLULAR_SIGNAL",
                        source = "android.telephony.TelephonyManager.getSimState",
                        collectedAtIso = nowIso,
                        availability = AvailabilityStatus.NOT_APPLICABLE,
                        reason = "No SIM card detected."
                    )
                ),
                qualityFlags = setOf(QualityFlag.PARTIAL)
            )
        }

        return when (val query = telephonyGateway.queryAllCellInfo(subscriptionId)) {
            is CellQueryResult.PermissionDenied -> CellularSnapshot(
                capturedAtIso = nowIso,
                subscriptionId = subscriptionId,
                simState = simState,
                radioTechnology = reportedRat,
                servingCellFound = false,
                neighborCellCount = 0,
                metrics = listOf(
                    unavailableMetric(
                        id = "cell-perm-denied",
                        code = "CELLULAR_CELL_INFO",
                        source = "android.telephony.TelephonyManager.getAllCellInfo",
                        collectedAtIso = nowIso,
                        availability = AvailabilityStatus.PERMISSION_REQUIRED,
                        reason = query.detail
                    )
                ),
                qualityFlags = setOf(QualityFlag.PARTIAL)
            )

            is CellQueryResult.Unsupported -> CellularSnapshot(
                capturedAtIso = nowIso,
                subscriptionId = subscriptionId,
                simState = simState,
                radioTechnology = reportedRat,
                servingCellFound = false,
                neighborCellCount = 0,
                metrics = listOf(
                    unavailableMetric(
                        id = "cell-unsupported",
                        code = "CELLULAR_CELL_INFO",
                        source = "android.telephony.TelephonyManager.getAllCellInfo",
                        collectedAtIso = nowIso,
                        availability = AvailabilityStatus.DEVICE_UNSUPPORTED,
                        reason = query.detail
                    )
                ),
                qualityFlags = setOf(QualityFlag.PARTIAL)
            )

            is CellQueryResult.Error -> CellularSnapshot(
                capturedAtIso = nowIso,
                subscriptionId = subscriptionId,
                simState = simState,
                radioTechnology = reportedRat,
                servingCellFound = false,
                neighborCellCount = 0,
                metrics = listOf(
                    unavailableMetric(
                        id = "cell-error",
                        code = "CELLULAR_CELL_INFO",
                        source = "android.telephony.TelephonyManager.getAllCellInfo",
                        collectedAtIso = nowIso,
                        availability = AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
                        reason = query.detail
                    )
                ),
                qualityFlags = setOf(QualityFlag.PARTIAL)
            )

            is CellQueryResult.Success -> {
                // Rule (05_ANDROID_PLATFORM_SPEC.md Sec 5): Never assume first cell in list is serving.
                val servingCell = query.cells.firstOrNull { it.isRegistered }
                val neighborCount = query.cells.count { !it.isRegistered }

                if (servingCell == null) {
                    CellularSnapshot(
                        capturedAtIso = nowIso,
                        subscriptionId = subscriptionId,
                        simState = simState,
                        radioTechnology = reportedRat,
                        servingCellFound = false,
                        neighborCellCount = neighborCount,
                        metrics = listOf(
                            unavailableMetric(
                                id = "cell-no-serving",
                                code = "CELLULAR_CELL_INFO",
                                source = "android.telephony.TelephonyManager.getAllCellInfo",
                                collectedAtIso = nowIso,
                                availability = AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
                                reason = "Platform returned no registered serving cell."
                            )
                        ),
                        qualityFlags = setOf(QualityFlag.PARTIAL)
                    )
                } else {
                    val isStale = servingCell.observedAgeMillis != null && servingCell.observedAgeMillis > staleThresholdMs
                    val observedAtIso = servingCell.observedAgeMillis?.let { age ->
                        Instant.ofEpochMilli((nowMs - age).coerceAtLeast(0L)).toString()
                    }
                    val baseQuality = buildSet {
                        add(QualityFlag.DEVICE_REPORTED)
                        if (isStale) add(QualityFlag.STALE_RADIO) else add(QualityFlag.VALID)
                    }

                    val metrics = mapCellMetrics(
                        cell = servingCell,
                        collectedAtIso = nowIso,
                        observedAtIso = observedAtIso,
                        baseQuality = baseQuality
                    )

                    CellularSnapshot(
                        capturedAtIso = nowIso,
                        subscriptionId = subscriptionId,
                        simState = simState,
                        radioTechnology = if (servingCell.radioTechnology != RadioTechnology.UNKNOWN) {
                            servingCell.radioTechnology
                        } else {
                            reportedRat
                        },
                        servingCellFound = true,
                        neighborCellCount = neighborCount,
                        metrics = metrics,
                        qualityFlags = baseQuality
                    )
                }
            }
        }
    }

    suspend fun runFullProbe(): CapabilityProbeReport {
        val nowIso = Instant.ofEpochMilli(clock.nowMillis()).toString()
        val capabilities = getCapabilities()
        val connectivity = captureConnectivitySnapshot()
        val subIds = telephonyGateway.getActiveSubscriptionIds()

        val snapshots = if (subIds.isEmpty()) {
            listOf(captureCellularSnapshot(subscriptionId = null))
        } else {
            subIds.map { subId -> captureCellularSnapshot(subscriptionId = subId) }
        }

        val notes = buildList {
            if (connectivity.activeTransport == NetworkTransport.WIFI) {
                add("Active default route is Wi-Fi; cellular metrics reflect standby/registered modem state only.")
            }
            if (connectivity.captivePortalDetected) {
                add("Captive portal detected on active network.")
            }
            if (!capabilities.hasFineLocationPermission) {
                add("ACCESS_FINE_LOCATION not granted; detailed CellInfo radio metrics will report PERMISSION_REQUIRED.")
            }
        }

        return CapabilityProbeReport(
            generatedAtIso = nowIso,
            capabilities = capabilities,
            connectivity = connectivity,
            activeSubscriptionIds = subIds,
            cellularSnapshots = snapshots,
            notes = notes
        )
    }

    private fun mapCellMetrics(
        cell: RawCellObservation,
        collectedAtIso: String,
        observedAtIso: String?,
        baseQuality: Set<QualityFlag>
    ): List<MetricValue> = when (cell.radioTechnology) {
        RadioTechnology.LTE -> listOf(
            mapIntMetric("lte-rsrp", "LTE_RSRP", cell.lteRsrpDbm, "dBm", "android.telephony.CellSignalStrengthLte.getRsrp", collectedAtIso, observedAtIso, baseQuality),
            mapIntMetric("lte-rsrq", "LTE_RSRQ", cell.lteRsrqDb, "dB", "android.telephony.CellSignalStrengthLte.getRsrq", collectedAtIso, observedAtIso, baseQuality),
            mapIntMetric("lte-rssi", "LTE_RSSI", cell.lteRssiDbm, "dBm", "android.telephony.CellSignalStrengthLte.getRssi", collectedAtIso, observedAtIso, baseQuality),
            // Rule (04_NETWORK_DOMAIN_SPEC.md Sec 3): Preserve RSSNR source; never collapse into generic SINR.
            mapIntMetric("lte-rssnr", "LTE_RSSNR", cell.lteRssnrDb, "dB", "android.telephony.CellSignalStrengthLte.getRssnr", collectedAtIso, observedAtIso, baseQuality),
            mapIntMetric("lte-cqi", "LTE_CQI", cell.lteCqi, "index", "android.telephony.CellSignalStrengthLte.getCqi", collectedAtIso, observedAtIso, baseQuality),
            mapIntMetric("lte-ta", "LTE_TIMING_ADVANCE", cell.lteTimingAdvance, "api_unit", "android.telephony.CellSignalStrengthLte.getTimingAdvance", collectedAtIso, observedAtIso, baseQuality)
        )

        RadioTechnology.NR, RadioTechnology.NR_NSA, RadioTechnology.NR_SA -> listOf(
            mapIntMetric("nr-ss-rsrp", "NR_SS_RSRP", cell.nrSsRsrpDbm, "dBm", "android.telephony.CellSignalStrengthNr.getSsRsrp", collectedAtIso, observedAtIso, baseQuality),
            mapIntMetric("nr-ss-rsrq", "NR_SS_RSRQ", cell.nrSsRsrqDb, "dB", "android.telephony.CellSignalStrengthNr.getSsRsrq", collectedAtIso, observedAtIso, baseQuality),
            mapIntMetric("nr-ss-sinr", "NR_SS_SINR", cell.nrSsSinrDb, "dB", "android.telephony.CellSignalStrengthNr.getSsSinr", collectedAtIso, observedAtIso, baseQuality)
        )

        else -> listOf(
            unavailableMetric(
                id = "cell-rat-unmapped",
                code = "CELLULAR_SIGNAL",
                source = "android.telephony.CellInfo",
                collectedAtIso = collectedAtIso,
                availability = AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
                reason = "Detailed metric extractor for RAT=${cell.radioTechnology} not mapped in spike."
            )
        )
    }

    private fun mapIntMetric(
        id: String,
        code: String,
        rawInt: Int?,
        unit: String,
        source: String,
        collectedAtIso: String,
        observedAtIso: String?,
        baseQuality: Set<QualityFlag>
    ): MetricValue {
        // Core invariant: CellInfo.UNAVAILABLE (Int.MAX_VALUE) or null MUST NEVER become 0.
        return if (rawInt == null || rawInt == PLATFORM_UNAVAILABLE_INT) {
            MetricValue(
                metricId = id,
                code = code,
                rawValue = rawInt?.toString(),
                numericValue = null,
                unit = unit,
                source = source,
                observedAtIso = observedAtIso,
                collectedAtIso = collectedAtIso,
                availability = AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
                limitationReason = "Platform returned CellInfo.UNAVAILABLE or null.",
                quality = emptySet()
            )
        } else {
            MetricValue(
                metricId = id,
                code = code,
                rawValue = rawInt.toString(),
                numericValue = rawInt.toDouble(),
                unit = unit,
                source = source,
                observedAtIso = observedAtIso,
                collectedAtIso = collectedAtIso,
                availability = AvailabilityStatus.AVAILABLE,
                limitationReason = null,
                quality = baseQuality
            )
        }
    }

    private fun unavailableMetric(
        id: String,
        code: String,
        source: String,
        collectedAtIso: String,
        availability: AvailabilityStatus,
        reason: String
    ) = MetricValue(
        metricId = id,
        code = code,
        rawValue = null,
        numericValue = null,
        unit = null,
        source = source,
        observedAtIso = null,
        collectedAtIso = collectedAtIso,
        availability = availability,
        limitationReason = reason,
        quality = emptySet()
    )
}
