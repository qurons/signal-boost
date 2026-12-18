package ai.signalboost.contracts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fake-gateway unit tests validating SignalDoc/05_ANDROID_PLATFORM_SPEC.md Sections 5 & 10.
 */
class CapabilityProbeEngineTest {

    private class FakeTelephonyGateway(
        var env: RawDeviceEnvironment = RawDeviceEnvironment(
            sdkInt = 36,
            deviceFamily = "TestPhone",
            hasTelephonyFeature = true,
            hasWifiFeature = true
        ),
        var perms: RawPermissionState = RawPermissionState(
            readPhoneStateGranted = true,
            fineLocationGranted = true
        ),
        var subIds: List<Int> = listOf(1),
        var simStates: Map<Int?, String> = mapOf(1 to "READY", null to "READY"),
        var dataRats: Map<Int?, RadioTechnology> = mapOf(1 to RadioTechnology.LTE, null to RadioTechnology.LTE),
        var cellResults: Map<Int?, CellQueryResult> = emptyMap()
    ) : SystemTelephonyGateway {
        override fun getDeviceEnvironment() = env
        override fun getPermissionState() = perms
        override fun getActiveSubscriptionIds() = subIds
        override fun getSimState(subscriptionId: Int?) = simStates[subscriptionId] ?: "UNKNOWN"
        override fun getDataNetworkType(subscriptionId: Int?) = dataRats[subscriptionId] ?: RadioTechnology.UNKNOWN
        override fun queryAllCellInfo(subscriptionId: Int?) =
            cellResults[subscriptionId] ?: CellQueryResult.Success(emptyList())
    }

    private class FakeConnectivityGateway(
        var state: RawConnectivityState = RawConnectivityState(
            activeTransport = NetworkTransport.CELLULAR,
            hasInternetCapability = true,
            internetValidated = true,
            captivePortalDetected = false,
            dnsServerCount = 2,
            isAirplaneModeOn = false
        )
    ) : SystemConnectivityGateway {
        override fun readConnectivity() = state
        override fun observeConnectivity(): Flow<RawConnectivityState> = emptyFlow()
    }

    private val fixedClock = ClockProvider { 1_766_053_800_000L } // 2025-12-18T10:30:00Z

    @Test
    fun `UNAVAILABLE values never become zero and preserve exact LTE source APIs`() = runBlocking {
        val telephony = FakeTelephonyGateway(
            cellResults = mapOf(
                1 to CellQueryResult.Success(
                    listOf(
                        // First cell is NOT registered (neighbor) — must be skipped as serving cell
                        RawCellObservation(
                            radioTechnology = RadioTechnology.LTE,
                            isRegistered = false,
                            observedAgeMillis = 500L,
                            lteRsrpDbm = -120
                        ),
                        // Second cell IS registered (serving)
                        RawCellObservation(
                            radioTechnology = RadioTechnology.LTE,
                            isRegistered = true,
                            observedAgeMillis = 1200L,
                            lteRsrpDbm = -95,
                            lteRsrqDb = -10,
                            lteRssiDbm = PLATFORM_UNAVAILABLE_INT,
                            lteRssnrDb = 14,
                            lteCqi = PLATFORM_UNAVAILABLE_INT,
                            lteTimingAdvance = null
                        )
                    )
                )
            )
        )
        val engine = CapabilityProbeEngine(telephony, FakeConnectivityGateway(), fixedClock)

        val snapshot = engine.captureCellularSnapshot(subscriptionId = 1)

        assertTrue(snapshot.servingCellFound)
        assertEquals(1, snapshot.neighborCellCount)
        assertEquals(RadioTechnology.LTE, snapshot.radioTechnology)

        val rsrp = snapshot.metrics.first { it.code == "LTE_RSRP" }
        assertEquals(AvailabilityStatus.AVAILABLE, rsrp.availability)
        assertEquals(-95.0, rsrp.numericValue!!, 0.001)
        assertEquals("dBm", rsrp.unit)
        assertTrue(rsrp.quality.contains(QualityFlag.VALID))

        val rssi = snapshot.metrics.first { it.code == "LTE_RSSI" }
        assertEquals(AvailabilityStatus.TEMPORARILY_UNAVAILABLE, rssi.availability)
        assertNull("UNAVAILABLE must never map to 0", rssi.numericValue)

        val rssnr = snapshot.metrics.first { it.code == "LTE_RSSNR" }
        assertEquals("android.telephony.CellSignalStrengthLte.getRssnr", rssnr.source)
        assertEquals(14.0, rssnr.numericValue!!, 0.001)

        val cqi = snapshot.metrics.first { it.code == "LTE_CQI" }
        assertEquals(AvailabilityStatus.TEMPORARILY_UNAVAILABLE, cqi.availability)
        assertNull(cqi.numericValue)

        val ta = snapshot.metrics.first { it.code == "LTE_TIMING_ADVANCE" }
        assertEquals(AvailabilityStatus.TEMPORARILY_UNAVAILABLE, ta.availability)
        assertNull(ta.numericValue)
    }

    @Test
    fun `permission denial does not crash and keeps connectivity functional`() = runBlocking {
        val telephony = FakeTelephonyGateway(
            perms = RawPermissionState(readPhoneStateGranted = false, fineLocationGranted = false),
            subIds = emptyList(),
            cellResults = mapOf(
                null to CellQueryResult.PermissionDenied("ACCESS_FINE_LOCATION denied by user")
            )
        )
        val connectivity = FakeConnectivityGateway(
            RawConnectivityState(
                activeTransport = NetworkTransport.WIFI,
                hasInternetCapability = true,
                internetValidated = true,
                captivePortalDetected = false,
                dnsServerCount = 2,
                isAirplaneModeOn = false
            )
        )
        val engine = CapabilityProbeEngine(telephony, connectivity, fixedClock)

        val report = engine.runFullProbe()

        assertEquals(NetworkTransport.WIFI, report.connectivity.activeTransport)
        assertTrue(report.connectivity.internetValidated)
        assertEquals(1, report.cellularSnapshots.size)
        val metric = report.cellularSnapshots.first().metrics.single()
        assertEquals(AvailabilityStatus.PERMISSION_REQUIRED, metric.availability)
        assertNull(metric.numericValue)

        val lteCap = report.capabilities.items.first { it.capabilityCode == "CELL_INFO_LTE_METRICS" }
        assertEquals(AvailabilityStatus.PERMISSION_REQUIRED, lteCap.availability)
    }

    @Test
    fun `stale radio timestamp marks STALE_RADIO quality flag`() = runBlocking {
        val telephony = FakeTelephonyGateway(
            cellResults = mapOf(
                1 to CellQueryResult.Success(
                    listOf(
                        RawCellObservation(
                            radioTechnology = RadioTechnology.NR,
                            isRegistered = true,
                            observedAgeMillis = 45_000L, // > 15s threshold
                            nrSsRsrpDbm = -102,
                            nrSsRsrqDb = -11,
                            nrSsSinrDb = 8
                        )
                    )
                )
            )
        )
        val engine = CapabilityProbeEngine(telephony, FakeConnectivityGateway(), fixedClock)

        val snapshot = engine.captureCellularSnapshot(subscriptionId = 1)
        assertTrue(snapshot.qualityFlags.contains(QualityFlag.STALE_RADIO))
        assertFalse(snapshot.qualityFlags.contains(QualityFlag.VALID))

        val ssRsrp = snapshot.metrics.first { it.code == "NR_SS_RSRP" }
        assertEquals(-102.0, ssRsrp.numericValue!!, 0.001)
        assertTrue(ssRsrp.quality.contains(QualityFlag.STALE_RADIO))
        assertNotNull(ssRsrp.observedAtIso)
    }

    @Test
    fun `dual SIM captures separate snapshots per active subscription`() = runBlocking {
        val telephony = FakeTelephonyGateway(
            subIds = listOf(1, 2),
            simStates = mapOf(1 to "READY", 2 to "READY"),
            dataRats = mapOf(1 to RadioTechnology.LTE, 2 to RadioTechnology.NR),
            cellResults = mapOf(
                1 to CellQueryResult.Success(
                    listOf(RawCellObservation(RadioTechnology.LTE, true, 500L, lteRsrpDbm = -88))
                ),
                2 to CellQueryResult.Success(
                    listOf(RawCellObservation(RadioTechnology.NR, true, 500L, nrSsRsrpDbm = -105))
                )
            )
        )
        val engine = CapabilityProbeEngine(telephony, FakeConnectivityGateway(), fixedClock)

        val report = engine.runFullProbe()
        assertEquals(listOf(1, 2), report.activeSubscriptionIds)
        assertEquals(2, report.cellularSnapshots.size)
        assertEquals(RadioTechnology.LTE, report.cellularSnapshots[0].radioTechnology)
        assertEquals(RadioTechnology.NR, report.cellularSnapshots[1].radioTechnology)
    }

    @Test
    fun `no SIM and captive portal edge states are explicitly represented`() = runBlocking {
        val telephony = FakeTelephonyGateway(
            subIds = emptyList(),
            simStates = mapOf(null to "ABSENT")
        )
        val connectivity = FakeConnectivityGateway(
            RawConnectivityState(
                activeTransport = NetworkTransport.WIFI,
                hasInternetCapability = true,
                internetValidated = false,
                captivePortalDetected = true,
                dnsServerCount = 1,
                isAirplaneModeOn = false
            )
        )
        val engine = CapabilityProbeEngine(telephony, connectivity, fixedClock)

        val report = engine.runFullProbe()
        assertTrue(report.connectivity.captivePortalDetected)
        assertFalse(report.connectivity.internetValidated)
        assertEquals("ABSENT", report.cellularSnapshots.single().simState)
        assertEquals(AvailabilityStatus.NOT_APPLICABLE, report.cellularSnapshots.single().metrics.single().availability)

        // Verify JSON serialization round-trip works cleanly with zero Android types
        val json = Json { prettyPrint = true }
        val encoded = json.encodeToString(report)
        val decoded = json.decodeFromString<CapabilityProbeReport>(encoded)
        assertEquals(report, decoded)
    }

    @Test
    fun `NR capability marks OS_RESTRICTED on Android API below 29`() = runBlocking {
        val telephony = FakeTelephonyGateway(
            env = RawDeviceEnvironment(sdkInt = 28, deviceFamily = "LegacyPhone", hasTelephonyFeature = true, hasWifiFeature = true)
        )
        val engine = CapabilityProbeEngine(telephony, FakeConnectivityGateway(), fixedClock)

        val caps = engine.getCapabilities()
        val nrCap = caps.items.first { it.capabilityCode == "CELL_INFO_NR_METRICS" }
        assertEquals(AvailabilityStatus.OS_RESTRICTED, nrCap.availability)
    }
}
