package ai.signalboost.app.platform

import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.CapabilityItem
import ai.signalboost.contracts.DEFAULT_STALE_THRESHOLD_MS
import ai.signalboost.contracts.DeviceNetworkCapabilities
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PLATFORM_UNAVAILABLE_INT
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.time.Instant
import java.util.UUID

/**
 * Pure JVM-testable normalization helpers enforcing SignalBoost AI radio invariants:
 *  - CellInfo.UNAVAILABLE / Int.MAX_VALUE / Int.MIN_VALUE NEVER becomes 0.
 *  - Radio observations older than DEFAULT_STALE_THRESHOLD_MS (15s) are tagged STALE_RADIO.
 *  - Out-of-physical-bounds readings are tagged OUT_OF_RANGE.
 */
object AndroidSignalNormalizer {

    fun normalizeIntMetric(
        metricId: String,
        code: String,
        rawValue: Int?,
        unit: String,
        source: String,
        collectedAtIso: String,
        observedAtIso: String?,
        ageMs: Long?,
        validRange: IntRange,
        staleThresholdMs: Long = DEFAULT_STALE_THRESHOLD_MS
    ): MetricValue {
        if (rawValue == null || rawValue == PLATFORM_UNAVAILABLE_INT || rawValue == Int.MIN_VALUE) {
            return MetricValue(
                metricId = metricId,
                code = code,
                rawValue = rawValue?.toString(),
                numericValue = null,
                unit = unit,
                source = source,
                observedAtIso = observedAtIso,
                collectedAtIso = collectedAtIso,
                availability = AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
                limitationReason = "Modem reported CellInfo.UNAVAILABLE; value omitted (never mapped to 0).",
                quality = setOf(QualityFlag.DEVICE_REPORTED)
            )
        }

        val flags = linkedSetOf(QualityFlag.DEVICE_REPORTED)
        val isStale = ageMs != null && ageMs > staleThresholdMs
        val isOutOfRange = rawValue !in validRange
        if (isStale) flags += QualityFlag.STALE_RADIO
        if (isOutOfRange) flags += QualityFlag.OUT_OF_RANGE
        if (!isStale && !isOutOfRange) flags += QualityFlag.VALID

        val limitation = when {
            isStale && isOutOfRange ->
                "Observation age (${ageMs}ms) exceeded ${staleThresholdMs}ms and value was outside expected range $validRange."
            isStale ->
                "Observation age (${ageMs}ms) exceeded ${staleThresholdMs}ms staleness limit."
            isOutOfRange ->
                "Value ($rawValue $unit) outside expected physical range $validRange."
            else -> null
        }

        return MetricValue(
            metricId = metricId,
            code = code,
            rawValue = rawValue.toString(),
            numericValue = rawValue.toDouble(),
            unit = unit,
            source = source,
            observedAtIso = observedAtIso,
            collectedAtIso = collectedAtIso,
            availability = AvailabilityStatus.AVAILABLE,
            limitationReason = limitation,
            quality = flags
        )
    }

    fun unavailableMetric(
        metricId: String,
        code: String,
        unit: String?,
        source: String,
        collectedAtIso: String,
        availability: AvailabilityStatus,
        reason: String
    ): MetricValue = MetricValue(
        metricId = metricId,
        code = code,
        rawValue = null,
        numericValue = null,
        unit = unit,
        source = source,
        observedAtIso = null,
        collectedAtIso = collectedAtIso,
        availability = availability,
        limitationReason = reason,
        quality = emptySet()
    )
}

/**
 * Android platform network and radio capability/snapshot collector (EPIC-02).
 * Uses only minimal manifest permissions (ACCESS_NETWORK_STATE, READ_PHONE_STATE, ACCESS_FINE_LOCATION).
 * Never logs raw cell IDs, SSIDs, BSSIDs, DNS IPs, or exact location.
 */
class AndroidNetworkCollector(context: Context) {

    companion object {
        const val CAPABILITY_PROFILE_VERSION = "android-cap-1.0.0"

        private val RSRP_RANGE = -156..-20
        private val RSRQ_RANGE = -40..0
        private val RSSI_CELL_RANGE = -120..-20
        private val SINR_RANGE = -30..45
        private val CQI_RANGE = 0..15
        private val TA_RANGE = 0..1282
        private val WIFI_RSSI_RANGE = -126..-10
    }

    private val appContext = context.applicationContext
    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val telephonyManager: TelephonyManager? =
        appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val subscriptionManager: SubscriptionManager? =
        appContext.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
    private val wifiManager: WifiManager? =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    fun hasReadPhoneStatePermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

    fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    fun collectCapabilities(): DeviceNetworkCapabilities {
        val pm = appContext.packageManager
        val hasTelephony = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        val hasWifi = pm.hasSystemFeature(PackageManager.FEATURE_WIFI)
        val hasPhonePerm = hasReadPhoneStatePermission()
        val hasLocPerm = hasFineLocationPermission()
        val deviceFamily = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

        val items = buildList {
            add(
                CapabilityItem(
                    capabilityCode = "CONNECTIVITY_STATE",
                    availability = if (connectivityManager != null) {
                        AvailabilityStatus.AVAILABLE
                    } else {
                        AvailabilityStatus.DEVICE_UNSUPPORTED
                    },
                    humanReadableReason = "Active transport, internet validation, and captive portal checks via ConnectivityManager."
                )
            )
            add(
                CapabilityItem(
                    capabilityCode = "CELLULAR_RADIO_METRICS",
                    availability = when {
                        !hasTelephony || telephonyManager == null -> AvailabilityStatus.DEVICE_UNSUPPORTED
                        !hasLocPerm -> AvailabilityStatus.PERMISSION_REQUIRED
                        else -> AvailabilityStatus.AVAILABLE
                    },
                    humanReadableReason = when {
                        !hasTelephony || telephonyManager == null -> "Device does not expose telephony hardware."
                        !hasLocPerm -> "Optional ACCESS_FINE_LOCATION permission needed for LTE/NR RSRP, RSRQ, and SINR."
                        else -> "Serving cell LTE/NR signal metrics available via TelephonyManager."
                    }
                )
            )
            add(
                CapabilityItem(
                    capabilityCode = "CELLULAR_NETWORK_TYPE",
                    availability = when {
                        !hasTelephony || telephonyManager == null -> AvailabilityStatus.DEVICE_UNSUPPORTED
                        !hasPhonePerm -> AvailabilityStatus.PERMISSION_REQUIRED
                        else -> AvailabilityStatus.AVAILABLE
                    },
                    humanReadableReason = when {
                        !hasTelephony || telephonyManager == null -> "Device does not expose telephony hardware."
                        !hasPhonePerm -> "Optional READ_PHONE_STATE permission needed for active SIM and data network type."
                        else -> "Active data network technology and SIM state available."
                    }
                )
            )
            add(
                CapabilityItem(
                    capabilityCode = "WIFI_RSSI",
                    availability = when {
                        !hasWifi -> AvailabilityStatus.DEVICE_UNSUPPORTED
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> AvailabilityStatus.AVAILABLE
                        else -> AvailabilityStatus.OS_RESTRICTED
                    },
                    humanReadableReason = when {
                        !hasWifi -> "Device does not expose Wi-Fi hardware."
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> "Available via NetworkCapabilities.signalStrength when connected to Wi-Fi."
                        else -> "Limited on Android API < 29 without additional Wi-Fi state permission."
                    }
                )
            )
            add(
                CapabilityItem(
                    capabilityCode = "END_TO_END_PERFORMANCE",
                    availability = AvailabilityStatus.AVAILABLE,
                    humanReadableReason = "DNS, HTTPS latency, jitter, and bounded download probe work without optional radio permissions."
                )
            )
        }

        return DeviceNetworkCapabilities(
            capabilityProfileVersion = CAPABILITY_PROFILE_VERSION,
            platform = Platform.ANDROID,
            sdkInt = Build.VERSION.SDK_INT,
            deviceFamily = deviceFamily,
            hasTelephonyFeature = hasTelephony,
            hasWifiFeature = hasWifi,
            hasReadPhoneStatePermission = hasPhonePerm,
            hasFineLocationPermission = hasLocPerm,
            items = items
        )
    }

    fun currentTransport(): NetworkTransport {
        val cm = connectivityManager ?: return NetworkTransport.UNKNOWN
        val activeNetwork = cm.activeNetwork ?: return NetworkTransport.NONE
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return NetworkTransport.UNKNOWN
        return mapTransport(caps)
    }

    fun collectSnapshot(
        sessionId: String,
        capturedAtIso: String = Instant.now().toString()
    ): NetworkSnapshot {
        val snapshotId = "snap-${UUID.randomUUID().toString().take(8)}"
        val metrics = mutableListOf<MetricValue>()
        val snapshotFlags = linkedSetOf<QualityFlag>()

        var metricSeq = 0
        fun nextMetricId(prefix: String): String = "$snapshotId-$prefix-${++metricSeq}"

        val airplaneModeOn = readAirplaneMode()
        metrics += MetricValue(
            metricId = nextMetricId("air"),
            code = "AIRPLANE_MODE",
            rawValue = airplaneModeOn.toString(),
            numericValue = null,
            unit = null,
            source = "Settings.Global.AIRPLANE_MODE_ON",
            observedAtIso = capturedAtIso,
            collectedAtIso = capturedAtIso,
            availability = AvailabilityStatus.AVAILABLE,
            quality = setOf(QualityFlag.VALID, QualityFlag.DEVICE_REPORTED)
        )

        val cm = connectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = if (activeNetwork != null) cm.getNetworkCapabilities(activeNetwork) else null
        val linkProps = if (activeNetwork != null) cm.getLinkProperties(activeNetwork) else null

        val transport = when {
            cm == null -> NetworkTransport.UNKNOWN
            activeNetwork == null -> NetworkTransport.NONE
            caps == null -> NetworkTransport.UNKNOWN
            else -> mapTransport(caps)
        }
        val internetValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val captivePortal = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        val dnsCount = linkProps?.dnsServers?.size

        metrics += MetricValue(
            metricId = nextMetricId("tr"),
            code = "ACTIVE_TRANSPORT",
            rawValue = transport.name,
            numericValue = null,
            unit = null,
            source = "ConnectivityManager.getNetworkCapabilities",
            observedAtIso = capturedAtIso,
            collectedAtIso = capturedAtIso,
            availability = if (cm != null) AvailabilityStatus.AVAILABLE else AvailabilityStatus.DEVICE_UNSUPPORTED,
            quality = setOf(QualityFlag.VALID, QualityFlag.DEVICE_REPORTED)
        )

        metrics += MetricValue(
            metricId = nextMetricId("val"),
            code = "INTERNET_VALIDATED",
            rawValue = internetValidated?.toString(),
            numericValue = null,
            unit = null,
            source = "NetworkCapabilities.NET_CAPABILITY_VALIDATED",
            observedAtIso = capturedAtIso,
            collectedAtIso = capturedAtIso,
            availability = if (caps != null) AvailabilityStatus.AVAILABLE else AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
            limitationReason = if (caps == null) "No active network capabilities available." else null,
            quality = setOf(QualityFlag.DEVICE_REPORTED)
        )

        metrics += MetricValue(
            metricId = nextMetricId("cap"),
            code = "CAPTIVE_PORTAL",
            rawValue = captivePortal?.toString(),
            numericValue = null,
            unit = null,
            source = "NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL",
            observedAtIso = capturedAtIso,
            collectedAtIso = capturedAtIso,
            availability = if (caps != null) AvailabilityStatus.AVAILABLE else AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
            limitationReason = if (caps == null) "No active network capabilities available." else null,
            quality = setOf(QualityFlag.DEVICE_REPORTED)
        )

        if (dnsCount != null) {
            metrics += MetricValue(
                metricId = nextMetricId("dnsc"),
                code = "DNS_SERVER_COUNT",
                rawValue = dnsCount.toString(),
                numericValue = dnsCount.toDouble(),
                unit = "count",
                source = "ConnectivityManager.getLinkProperties",
                observedAtIso = capturedAtIso,
                collectedAtIso = capturedAtIso,
                availability = AvailabilityStatus.AVAILABLE,
                quality = setOf(QualityFlag.VALID, QualityFlag.DEVICE_REPORTED)
            )
        }

        // Collect Wi-Fi RSSI safely when connected to Wi-Fi
        if (transport == NetworkTransport.WIFI) {
            metrics += collectWifiRssiMetric(
                metricId = nextMetricId("wifi"),
                caps = caps,
                collectedAtIso = capturedAtIso
            )
        }

        // Collect Cellular telemetry (network type, SIM state, serving cell signal metrics)
        val radioTech = collectCellularMetrics(
            transport = transport,
            collectedAtIso = capturedAtIso,
            nextMetricId = ::nextMetricId,
            outMetrics = metrics,
            outSnapshotFlags = snapshotFlags
        )

        if (metrics.any { it.quality.contains(QualityFlag.STALE_RADIO) }) {
            snapshotFlags += QualityFlag.STALE_RADIO
        }
        if (snapshotFlags.isEmpty()) {
            snapshotFlags += QualityFlag.VALID
        }

        return NetworkSnapshot(
            snapshotId = snapshotId,
            sessionId = sessionId,
            platform = Platform.ANDROID,
            capturedAtIso = capturedAtIso,
            transport = transport,
            radioTechnology = radioTech,
            internetValidated = internetValidated,
            captivePortalDetected = captivePortal,
            capabilityProfileVersion = CAPABILITY_PROFILE_VERSION,
            metrics = metrics,
            qualityFlags = snapshotFlags
        )
    }

    private fun collectWifiRssiMetric(
        metricId: String,
        caps: NetworkCapabilities?,
        collectedAtIso: String
    ): MetricValue {
        // Primary path (API 29+): NetworkCapabilities.signalStrength (no extra ACCESS_WIFI_STATE required)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && caps != null) {
            val sig = caps.signalStrength
            if (sig != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED &&
                sig != Int.MIN_VALUE &&
                sig != PLATFORM_UNAVAILABLE_INT
            ) {
                return AndroidSignalNormalizer.normalizeIntMetric(
                    metricId = metricId,
                    code = "WIFI_RSSI",
                    rawValue = sig,
                    unit = "dBm",
                    source = "NetworkCapabilities.signalStrength",
                    collectedAtIso = collectedAtIso,
                    observedAtIso = collectedAtIso,
                    ageMs = 0L,
                    validRange = WIFI_RSSI_RANGE
                )
            }
        }

        // Safe fallback: WifiManager (only where available and permitted; catches SecurityException)
        val wm = wifiManager
        if (wm != null) {
            try {
                @Suppress("DEPRECATION")
                val info = wm.connectionInfo
                val rssi = info?.rssi
                if (rssi != null && rssi != -127 && rssi != Int.MIN_VALUE && rssi != PLATFORM_UNAVAILABLE_INT) {
                    return AndroidSignalNormalizer.normalizeIntMetric(
                        metricId = metricId,
                        code = "WIFI_RSSI",
                        rawValue = rssi,
                        unit = "dBm",
                        source = "WifiManager.connectionInfo.rssi",
                        collectedAtIso = collectedAtIso,
                        observedAtIso = collectedAtIso,
                        ageMs = 0L,
                        validRange = WIFI_RSSI_RANGE
                    )
                }
            } catch (_: SecurityException) {
                return AndroidSignalNormalizer.unavailableMetric(
                    metricId = metricId,
                    code = "WIFI_RSSI",
                    unit = "dBm",
                    source = "WifiManager.connectionInfo.rssi",
                    collectedAtIso = collectedAtIso,
                    availability = AvailabilityStatus.PERMISSION_REQUIRED,
                    reason = "OS denied Wi-Fi signal strength read (SecurityException)."
                )
            }
        }

        return AndroidSignalNormalizer.unavailableMetric(
            metricId = metricId,
            code = "WIFI_RSSI",
            unit = "dBm",
            source = "ConnectivityManager/WifiManager",
            collectedAtIso = collectedAtIso,
            availability = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                AvailabilityStatus.TEMPORARILY_UNAVAILABLE
            } else {
                AvailabilityStatus.OS_RESTRICTED
            },
            reason = "Wi-Fi RSSI was not reported by the OS for the active Wi-Fi link."
        )
    }

    @SuppressLint("MissingPermission")
    private fun collectCellularMetrics(
        transport: NetworkTransport,
        collectedAtIso: String,
        nextMetricId: (String) -> String,
        outMetrics: MutableList<MetricValue>,
        outSnapshotFlags: MutableSet<QualityFlag>
    ): RadioTechnology? {
        val baseTm = telephonyManager
        val hasTelephony = appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        if (!hasTelephony || baseTm == null) {
            if (transport == NetworkTransport.CELLULAR) {
                outMetrics += AndroidSignalNormalizer.unavailableMetric(
                    metricId = nextMetricId("rsrp"),
                    code = "LTE_RSRP",
                    unit = "dBm",
                    source = "TelephonyManager",
                    collectedAtIso = collectedAtIso,
                    availability = AvailabilityStatus.DEVICE_UNSUPPORTED,
                    reason = "TelephonyManager is unavailable on this device."
                )
            }
            return null
        }

        val activeSubId = resolveDataSubscriptionId()
        val tm = if (activeSubId != null) baseTm.createForSubscriptionId(activeSubId) else baseTm

        // SIM state
        val simState = try {
            mapSimState(tm.simState)
        } catch (_: SecurityException) {
            "PERMISSION_REQUIRED"
        }
        outMetrics += MetricValue(
            metricId = nextMetricId("sim"),
            code = "SIM_STATE",
            rawValue = simState,
            numericValue = null,
            unit = null,
            source = "TelephonyManager.simState",
            observedAtIso = collectedAtIso,
            collectedAtIso = collectedAtIso,
            availability = if (simState == "PERMISSION_REQUIRED") {
                AvailabilityStatus.PERMISSION_REQUIRED
            } else {
                AvailabilityStatus.AVAILABLE
            },
            quality = setOf(QualityFlag.DEVICE_REPORTED)
        )

        // Data network technology (requires READ_PHONE_STATE)
        var radioTech: RadioTechnology = RadioTechnology.UNKNOWN
        if (hasReadPhoneStatePermission()) {
            try {
                radioTech = mapNetworkType(tm.dataNetworkType)
                outMetrics += MetricValue(
                    metricId = nextMetricId("rat"),
                    code = "DATA_NETWORK_TYPE",
                    rawValue = radioTech.name,
                    numericValue = null,
                    unit = null,
                    source = "TelephonyManager.dataNetworkType",
                    observedAtIso = collectedAtIso,
                    collectedAtIso = collectedAtIso,
                    availability = AvailabilityStatus.AVAILABLE,
                    quality = setOf(QualityFlag.VALID, QualityFlag.DEVICE_REPORTED)
                )
            } catch (_: SecurityException) {
                outMetrics += AndroidSignalNormalizer.unavailableMetric(
                    metricId = nextMetricId("rat"),
                    code = "DATA_NETWORK_TYPE",
                    unit = null,
                    source = "TelephonyManager.dataNetworkType",
                    collectedAtIso = collectedAtIso,
                    availability = AvailabilityStatus.PERMISSION_REQUIRED,
                    reason = "READ_PHONE_STATE denied by OS (SecurityException)."
                )
            }
        } else {
            outMetrics += AndroidSignalNormalizer.unavailableMetric(
                metricId = nextMetricId("rat"),
                code = "DATA_NETWORK_TYPE",
                unit = null,
                source = "TelephonyManager.dataNetworkType",
                collectedAtIso = collectedAtIso,
                availability = AvailabilityStatus.PERMISSION_REQUIRED,
                reason = "Optional READ_PHONE_STATE permission not granted."
            )
        }

        // Serving cell metrics via TelephonyManager.allCellInfo (requires ACCESS_FINE_LOCATION)
        if (!hasFineLocationPermission()) {
            if (transport == NetworkTransport.CELLULAR) {
                outMetrics += AndroidSignalNormalizer.unavailableMetric(
                    metricId = nextMetricId("rsrp"),
                    code = "LTE_RSRP",
                    unit = "dBm",
                    source = "TelephonyManager.allCellInfo",
                    collectedAtIso = collectedAtIso,
                    availability = AvailabilityStatus.PERMISSION_REQUIRED,
                    reason = "Optional ACCESS_FINE_LOCATION permission required by Android to read serving cell RSRP/RSRQ/SINR."
                )
                outSnapshotFlags += QualityFlag.PARTIAL
            }
            return radioTech
        }

        val allCells: List<CellInfo> = try {
            tm.allCellInfo ?: emptyList()
        } catch (_: SecurityException) {
            if (transport == NetworkTransport.CELLULAR) {
                outMetrics += AndroidSignalNormalizer.unavailableMetric(
                    metricId = nextMetricId("rsrp"),
                    code = "LTE_RSRP",
                    unit = "dBm",
                    source = "TelephonyManager.allCellInfo",
                    collectedAtIso = collectedAtIso,
                    availability = AvailabilityStatus.PERMISSION_REQUIRED,
                    reason = "OS denied TelephonyManager.allCellInfo (SecurityException)."
                )
                outSnapshotFlags += QualityFlag.PARTIAL
            }
            return radioTech
        }

        // Strictly select registered serving cell first; never mistake neighbor cell for serving cell.
        val registeredCells = allCells.filter { it.isRegistered }
        val servingCell = registeredCells.firstOrNull {
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && it is CellInfoNr) || it is CellInfoLte
        } ?: registeredCells.firstOrNull()

        if (servingCell == null) {
            if (transport == NetworkTransport.CELLULAR) {
                outMetrics += AndroidSignalNormalizer.unavailableMetric(
                    metricId = nextMetricId("rsrp"),
                    code = "LTE_RSRP",
                    unit = "dBm",
                    source = "TelephonyManager.allCellInfo",
                    collectedAtIso = collectedAtIso,
                    availability = AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
                    reason = "Modem returned no registered serving cell observation."
                )
            }
            return radioTech
        }

        val ageMs = computeCellAgeMillis(servingCell)
        val observedAtIso = if (ageMs != null) {
            runCatching { Instant.parse(collectedAtIso).minusMillis(ageMs).toString() }.getOrNull()
        } else {
            null
        }

        when {
            servingCell is CellInfoLte -> {
                if (radioTech == RadioTechnology.UNKNOWN) radioTech = RadioTechnology.LTE
                val s: CellSignalStrengthLte = servingCell.cellSignalStrength
                outMetrics += AndroidSignalNormalizer.normalizeIntMetric(
                    metricId = nextMetricId("rsrp"),
                    code = "LTE_RSRP",
                    rawValue = sanitizeUnavailable(s.rsrp),
                    unit = "dBm",
                    source = "CellSignalStrengthLte.rsrp",
                    collectedAtIso = collectedAtIso,
                    observedAtIso = observedAtIso,
                    ageMs = ageMs,
                    validRange = RSRP_RANGE
                )
                outMetrics += AndroidSignalNormalizer.normalizeIntMetric(
                    metricId = nextMetricId("rsrq"),
                    code = "LTE_RSRQ",
                    rawValue = sanitizeUnavailable(s.rsrq),
                    unit = "dB",
                    source = "CellSignalStrengthLte.rsrq",
                    collectedAtIso = collectedAtIso,
                    observedAtIso = observedAtIso,
                    ageMs = ageMs,
                    validRange = RSRQ_RANGE
                )
                outMetrics += AndroidSignalNormalizer.normalizeIntMetric(
                    metricId = nextMetricId("sinr"),
                    code = "LTE_RSSNR",
                    rawValue = sanitizeUnavailable(s.rssnr),
                    unit = "dB",
                    source = "CellSignalStrengthLte.rssnr",
                    collectedAtIso = collectedAtIso,
                    observedAtIso = observedAtIso,
                    ageMs = ageMs,
                    validRange = SINR_RANGE
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    outMetrics += AndroidSignalNormalizer.normalizeIntMetric(
                        metricId = nextMetricId("rssi"),
                        code = "LTE_RSSI",
                        rawValue = sanitizeUnavailable(s.rssi),
                        unit = "dBm",
                        source = "CellSignalStrengthLte.rssi",
                        collectedAtIso = collectedAtIso,
                        observedAtIso = observedAtIso,
                        ageMs = ageMs,
                        validRange = RSSI_CELL_RANGE
                    )
                }
                outMetrics += AndroidSignalNormalizer.normalizeIntMetric(
                    metricId = nextMetricId("cqi"),
                    code = "LTE_CQI",
                    rawValue = sanitizeUnavailable(s.cqi),
                    unit = "index",
                    source = "CellSignalStrengthLte.cqi",
                    collectedAtIso = collectedAtIso,
                    observedAtIso = observedAtIso,
                    ageMs = ageMs,
                    validRange = CQI_RANGE
                )
                outMetrics += AndroidSignalNormalizer.normalizeIntMetric(
                    metricId = nextMetricId("ta"),
                    code = "LTE_TIMING_ADVANCE",
                    rawValue = sanitizeUnavailable(s.timingAdvance),
                    unit = "ta",
                    source = "CellSignalStrengthLte.timingAdvance",
                    collectedAtIso = collectedAtIso,
                    observedAtIso = observedAtIso,
                    ageMs = ageMs,
                    validRange = TA_RANGE
                )
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && servingCell is CellInfoNr -> {
                if (radioTech == RadioTechnology.UNKNOWN) radioTech = RadioTechnology.NR
                val s = servingCell.cellSignalStrength as? CellSignalStrengthNr
                outMetrics += AndroidSignalNormalizer.normalizeIntMetric(
                    metricId = nextMetricId("nrrsrp"),
                    code = "NR_SS_RSRP",
                    rawValue = s?.let { sanitizeUnavailable(it.ssRsrp) },
                    unit = "dBm",
                    source = "CellSignalStrengthNr.ssRsrp",
                    collectedAtIso = collectedAtIso,
                    observedAtIso = observedAtIso,
                    ageMs = ageMs,
                    validRange = RSRP_RANGE
                )
                outMetrics += AndroidSignalNormalizer.normalizeIntMetric(
                    metricId = nextMetricId("nrrsrq"),
                    code = "NR_SS_RSRQ",
                    rawValue = s?.let { sanitizeUnavailable(it.ssRsrq) },
                    unit = "dB",
                    source = "CellSignalStrengthNr.ssRsrq",
                    collectedAtIso = collectedAtIso,
                    observedAtIso = observedAtIso,
                    ageMs = ageMs,
                    validRange = RSRQ_RANGE
                )
                outMetrics += AndroidSignalNormalizer.normalizeIntMetric(
                    metricId = nextMetricId("nrsinr"),
                    code = "NR_SS_SINR",
                    rawValue = s?.let { sanitizeUnavailable(it.ssSinr) },
                    unit = "dB",
                    source = "CellSignalStrengthNr.ssSinr",
                    collectedAtIso = collectedAtIso,
                    observedAtIso = observedAtIso,
                    ageMs = ageMs,
                    validRange = SINR_RANGE
                )
            }

            servingCell is CellInfoWcdma -> {
                if (radioTech == RadioTechnology.UNKNOWN) radioTech = RadioTechnology.UMTS
            }

            servingCell is CellInfoGsm -> {
                if (radioTech == RadioTechnology.UNKNOWN) radioTech = RadioTechnology.GSM
            }
        }

        return radioTech
    }

    @SuppressLint("MissingPermission")
    private fun resolveDataSubscriptionId(): Int? {
        val defaultDataSub = SubscriptionManager.getDefaultDataSubscriptionId()
        if (defaultDataSub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            return defaultDataSub
        }
        if (!hasReadPhoneStatePermission()) return null
        return try {
            subscriptionManager?.activeSubscriptionInfoList?.firstOrNull()?.subscriptionId
        } catch (_: SecurityException) {
            null
        }
    }

    private fun computeCellAgeMillis(info: CellInfo): Long? {
        val elapsedNowMs = SystemClock.elapsedRealtime()
        val cellElapsedMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            info.timestampMillis
        } else {
            @Suppress("DEPRECATION")
            info.timeStamp / 1_000_000L
        }
        return if (cellElapsedMs > 0L && elapsedNowMs >= cellElapsedMs) {
            elapsedNowMs - cellElapsedMs
        } else {
            null
        }
    }

    private fun sanitizeUnavailable(value: Int): Int {
        return if (value == CellInfo.UNAVAILABLE || value == Int.MAX_VALUE) {
            PLATFORM_UNAVAILABLE_INT
        } else {
            value
        }
    }

    private fun readAirplaneMode(): Boolean {
        return runCatching {
            Settings.Global.getInt(
                appContext.contentResolver,
                Settings.Global.AIRPLANE_MODE_ON,
                0
            ) != 0
        }.getOrDefault(false)
    }

    private fun mapTransport(caps: NetworkCapabilities): NetworkTransport = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkTransport.WIFI
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkTransport.CELLULAR
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkTransport.ETHERNET
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkTransport.VPN
        else -> NetworkTransport.OTHER
    }

    private fun mapSimState(state: Int): String = when (state) {
        TelephonyManager.SIM_STATE_ABSENT -> "ABSENT"
        TelephonyManager.SIM_STATE_READY -> "READY"
        TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN_REQUIRED"
        TelephonyManager.SIM_STATE_PUK_REQUIRED -> "PUK_REQUIRED"
        TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "NETWORK_LOCKED"
        TelephonyManager.SIM_STATE_NOT_READY -> "NOT_READY"
        else -> "UNKNOWN"
    }

    private fun mapNetworkType(type: Int): RadioTechnology = when (type) {
        TelephonyManager.NETWORK_TYPE_LTE -> RadioTechnology.LTE
        TelephonyManager.NETWORK_TYPE_NR -> RadioTechnology.NR
        TelephonyManager.NETWORK_TYPE_UMTS,
        TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSPAP -> RadioTechnology.UMTS
        TelephonyManager.NETWORK_TYPE_GSM,
        TelephonyManager.NETWORK_TYPE_GPRS,
        TelephonyManager.NETWORK_TYPE_EDGE -> RadioTechnology.GSM
        TelephonyManager.NETWORK_TYPE_UNKNOWN -> RadioTechnology.UNKNOWN
        else -> RadioTechnology.OTHER
    }
}
