package ai.signalboost.probe

import ai.signalboost.contracts.CellQueryResult
import ai.signalboost.contracts.PLATFORM_UNAVAILABLE_INT
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.contracts.RawCellObservation
import ai.signalboost.contracts.RawDeviceEnvironment
import ai.signalboost.contracts.RawPermissionState
import ai.signalboost.contracts.SystemTelephonyGateway
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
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

/**
 * Native Android Telephony adapter (SignalDoc/05_ANDROID_PLATFORM_SPEC.md).
 * Strictly isolated inside :app; maps Android framework types into pure Kotlin DTOs.
 */
class RealAndroidTelephonyGateway(
    context: Context
) : SystemTelephonyGateway {

    private val appContext = context.applicationContext
    private val telephonyManager: TelephonyManager? =
        appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val subscriptionManager: SubscriptionManager? =
        appContext.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager

    override fun getDeviceEnvironment(): RawDeviceEnvironment {
        val pm = appContext.packageManager
        val family = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        return RawDeviceEnvironment(
            sdkInt = Build.VERSION.SDK_INT,
            deviceFamily = family,
            hasTelephonyFeature = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY),
            hasWifiFeature = pm.hasSystemFeature(PackageManager.FEATURE_WIFI)
        )
    }

    override fun getPermissionState(): RawPermissionState {
        val readPhone = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        val fineLoc = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return RawPermissionState(
            readPhoneStateGranted = readPhone,
            fineLocationGranted = fineLoc
        )
    }

    @SuppressLint("MissingPermission")
    override fun getActiveSubscriptionIds(): List<Int> {
        if (!getPermissionState().readPhoneStateGranted) return emptyList()
        return try {
            subscriptionManager?.activeSubscriptionInfoList?.map { it.subscriptionId } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    override fun getSimState(subscriptionId: Int?): String {
        val tm = managerFor(subscriptionId) ?: return "UNSUPPORTED"
        val state = try {
            tm.simState
        } catch (_: SecurityException) {
            return "PERMISSION_REQUIRED"
        }
        return when (state) {
            TelephonyManager.SIM_STATE_ABSENT -> "ABSENT"
            TelephonyManager.SIM_STATE_READY -> "READY"
            TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN_REQUIRED"
            TelephonyManager.SIM_STATE_PUK_REQUIRED -> "PUK_REQUIRED"
            TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "NETWORK_LOCKED"
            TelephonyManager.SIM_STATE_NOT_READY -> "NOT_READY"
            else -> "UNKNOWN"
        }
    }

    @SuppressLint("MissingPermission")
    override fun getDataNetworkType(subscriptionId: Int?): RadioTechnology {
        val tm = managerFor(subscriptionId) ?: return RadioTechnology.UNKNOWN
        if (!getPermissionState().readPhoneStateGranted) return RadioTechnology.UNKNOWN
        val type = try {
            tm.dataNetworkType
        } catch (_: SecurityException) {
            return RadioTechnology.UNKNOWN
        }
        return mapNetworkType(type)
    }

    @SuppressLint("MissingPermission")
    override fun queryAllCellInfo(subscriptionId: Int?): CellQueryResult {
        val tm = managerFor(subscriptionId)
            ?: return CellQueryResult.Unsupported("TelephonyManager service unavailable.")
        if (!getPermissionState().fineLocationGranted) {
            return CellQueryResult.PermissionDenied(
                "ACCESS_FINE_LOCATION is required by Android to read TelephonyManager.allCellInfo."
            )
        }
        return try {
            val rawCells = tm.allCellInfo ?: emptyList()
            val mapped = rawCells.mapNotNull { mapCellInfo(it) }
            CellQueryResult.Success(mapped)
        } catch (se: SecurityException) {
            CellQueryResult.PermissionDenied(se.message ?: "SecurityException reading allCellInfo")
        } catch (t: Throwable) {
            CellQueryResult.Error(t.javaClass.simpleName + ": " + (t.message ?: "unexpected error"))
        }
    }

    private fun managerFor(subscriptionId: Int?): TelephonyManager? {
        val base = telephonyManager ?: return null
        return if (subscriptionId != null) {
            base.createForSubscriptionId(subscriptionId)
        } else {
            base
        }
    }

    private fun mapCellInfo(info: CellInfo): RawCellObservation? {
        val ageMs = computeAgeMillis(info)
        return when {
            info is CellInfoLte -> {
                val s: CellSignalStrengthLte = info.cellSignalStrength
                val rssi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    normalizeUnavailable(s.rssi)
                } else {
                    PLATFORM_UNAVAILABLE_INT
                }
                RawCellObservation(
                    radioTechnology = RadioTechnology.LTE,
                    isRegistered = info.isRegistered,
                    observedAgeMillis = ageMs,
                    lteRsrpDbm = normalizeUnavailable(s.rsrp),
                    lteRsrqDb = normalizeUnavailable(s.rsrq),
                    lteRssiDbm = rssi,
                    lteRssnrDb = normalizeUnavailable(s.rssnr),
                    lteCqi = normalizeUnavailable(s.cqi),
                    lteTimingAdvance = normalizeUnavailable(s.timingAdvance)
                )
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info is CellInfoNr -> {
                val s = info.cellSignalStrength as? CellSignalStrengthNr
                RawCellObservation(
                    radioTechnology = RadioTechnology.NR,
                    isRegistered = info.isRegistered,
                    observedAgeMillis = ageMs,
                    nrSsRsrpDbm = s?.let { normalizeUnavailable(it.ssRsrp) },
                    nrSsRsrqDb = s?.let { normalizeUnavailable(it.ssRsrq) },
                    nrSsSinrDb = s?.let { normalizeUnavailable(it.ssSinr) }
                )
            }

            info is CellInfoWcdma -> RawCellObservation(
                radioTechnology = RadioTechnology.UMTS,
                isRegistered = info.isRegistered,
                observedAgeMillis = ageMs
            )

            info is CellInfoGsm -> RawCellObservation(
                radioTechnology = RadioTechnology.GSM,
                isRegistered = info.isRegistered,
                observedAgeMillis = ageMs
            )

            else -> RawCellObservation(
                radioTechnology = RadioTechnology.OTHER,
                isRegistered = info.isRegistered,
                observedAgeMillis = ageMs
            )
        }
    }

    private fun computeAgeMillis(info: CellInfo): Long? {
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

    private fun normalizeUnavailable(value: Int): Int {
        return if (value == CellInfo.UNAVAILABLE || value == Int.MAX_VALUE) {
            PLATFORM_UNAVAILABLE_INT
        } else {
            value
        }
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
