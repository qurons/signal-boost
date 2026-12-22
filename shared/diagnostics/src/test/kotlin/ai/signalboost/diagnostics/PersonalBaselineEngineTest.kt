package ai.signalboost.diagnostics

import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.MethodComparability
import ai.signalboost.domain.SessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalBaselineEngineTest {

    private fun makeSession(
        id: String,
        transport: NetworkTransport = NetworkTransport.CELLULAR,
        rat: RadioTechnology? = RadioTechnology.LTE,
        endpoint: String = "ep-uz-1",
        methodVersion: String = "perf-1.0.0",
        downloadBps: Long? = 20_000_000L,
        uploadBps: Long? = 8_000_000L,
        latencyMs: Double? = 30.0,
        rsrpDbm: Double? = -92.0,
        measurementStatus: MeasurementStatus = MeasurementStatus.COMPLETED,
        qualityFlags: Set<QualityFlag> = emptySet()
    ): DiagnosticSession {
        val snapshots = if (rsrpDbm != null) {
            listOf(
                NetworkSnapshot(
                    snapshotId = "snap-$id",
                    sessionId = id,
                    platform = Platform.ANDROID,
                    capturedAtIso = "2026-12-22T10:00:00Z",
                    transport = transport,
                    radioTechnology = rat,
                    capabilityProfileVersion = "android-v1",
                    metrics = listOf(
                        MetricValue(
                            metricId = "m-rsrp-$id",
                            code = if (transport == NetworkTransport.WIFI) "WIFI_RSSI" else "LTE_RSRP",
                            numericValue = rsrpDbm,
                            unit = "dBm",
                            source = "test",
                            collectedAtIso = "2026-12-22T10:00:00Z",
                            availability = AvailabilityStatus.AVAILABLE
                        )
                    )
                )
            )
        } else {
            emptyList()
        }

        val measurements = if (downloadBps != null || uploadBps != null || latencyMs != null) {
            listOf(
                PerformanceMeasurement(
                    measurementId = "perf-$id",
                    sessionId = id,
                    testMethodVersion = methodVersion,
                    endpointId = endpoint,
                    endpointRegion = "uz-tashkent",
                    startedAtIso = "2026-12-22T10:00:01Z",
                    completedAtIso = "2026-12-22T10:00:06Z",
                    downloadBps = downloadBps,
                    uploadBps = uploadBps,
                    latencyMs = latencyMs,
                    status = measurementStatus,
                    qualityFlags = qualityFlags
                )
            )
        } else {
            emptyList()
        }

        return DiagnosticSession(
            sessionId = id,
            clientSessionId = id,
            platform = Platform.ANDROID,
            appVersion = "0.1.0",
            osVersion = "15",
            capabilityProfileVersion = "android-v1",
            transport = transport,
            radioTechnology = rat,
            startedAtIso = "2026-12-22T10:00:00Z",
            status = SessionStatus.COMPLETED,
            snapshots = snapshots,
            measurements = measurements
        )
    }

    @Test
    fun `returns INSUFFICIENT_HISTORY when fewer than minSessions exist on matching transport`() {
        val history = listOf(
            makeSession("c1", transport = NetworkTransport.CELLULAR),
            makeSession("c2", transport = NetworkTransport.CELLULAR),
            // Wi-Fi sessions must never leak into the Cellular baseline
            makeSession("w1", transport = NetworkTransport.WIFI, rat = null, downloadBps = 100_000_000L),
            makeSession("w2", transport = NetworkTransport.WIFI, rat = null, downloadBps = 110_000_000L)
        )
        val current = makeSession("c-now", transport = NetworkTransport.CELLULAR)

        val eval = PersonalBaselineEngine.evaluateAgainstBaseline(current, history)
        assertEquals(BaselineStatus.INSUFFICIENT_HISTORY, eval.profile.status)
        assertEquals(2, eval.profile.sessionCount)
        assertEquals(BaselineDeviation.INSUFFICIENT_HISTORY, eval.deviation)
        assertEquals(MethodComparability.NOT_COMPARABLE, eval.methodComparability)
    }

    @Test
    fun `excludes cancelled or failed measurements and classifies WORSE, TYPICAL, and BETTER accurately`() {
        val history = listOf(
            makeSession("h1", downloadBps = 18_000_000L, latencyMs = 28.0, rsrpDbm = -90.0),
            makeSession("h2", downloadBps = 20_000_000L, latencyMs = 30.0, rsrpDbm = -92.0),
            makeSession("h3", downloadBps = 22_000_000L, latencyMs = 32.0, rsrpDbm = -94.0),
            makeSession("h4", downloadBps = 20_000_000L, latencyMs = 30.0, rsrpDbm = -92.0),
            makeSession("h5", downloadBps = 20_000_000L, latencyMs = 30.0, rsrpDbm = -92.0),
            // Cancelled measurement with bogus low speed must be ignored
            makeSession(
                "h-cancelled",
                downloadBps = 500_000L,
                latencyMs = 900.0,
                rsrpDbm = null,
                measurementStatus = MeasurementStatus.CANCELLED,
                qualityFlags = setOf(QualityFlag.CANCELLED)
            )
        )

        val worse = makeSession("now-worse", downloadBps = 8_000_000L, latencyMs = 75.0, rsrpDbm = -93.0)
        val worseEval = PersonalBaselineEngine.evaluateAgainstBaseline(worse, history + worse)
        assertEquals(BaselineStatus.READY, worseEval.profile.status)
        assertEquals(5, worseEval.profile.sessionCount)
        assertEquals(ConfidenceBand.MEDIUM, worseEval.profile.confidence)
        assertEquals(MethodComparability.COMPARABLE, worseEval.methodComparability)
        assertEquals(BaselineDeviation.WORSE_THAN_USUAL, worseEval.deviation)
        assertEquals(20.0, worseEval.profile.downloadMbps!!.median, 1e-6)
        assertEquals(-60.0, worseEval.downloadDeltaPct!!, 1e-6)
        assertEquals(45.0, worseEval.latencyDeltaMs!!, 1e-6)

        val typical = makeSession("now-typical", downloadBps = 21_000_000L, latencyMs = 31.0, rsrpDbm = -91.0)
        val typicalEval = PersonalBaselineEngine.evaluateAgainstBaseline(typical, history)
        assertEquals(BaselineDeviation.TYPICAL, typicalEval.deviation)

        val better = makeSession("now-better", downloadBps = 35_000_000L, latencyMs = 20.0, rsrpDbm = -84.0)
        val betterEval = PersonalBaselineEngine.evaluateAgainstBaseline(better, history)
        assertEquals(BaselineDeviation.BETTER_THAN_USUAL, betterEval.deviation)
        assertNotNull(betterEval.signalDeltaDbm)
        assertEquals(8.0, betterEval.signalDeltaDbm!!, 1e-6)
    }

    @Test
    fun `annotates endpoint and method version differences as PARTIALLY_COMPARABLE`() {
        val history = listOf(
            makeSession("e1", endpoint = "ep-uz-1", methodVersion = "perf-1.0.0"),
            makeSession("e2", endpoint = "ep-uz-1", methodVersion = "perf-1.0.0"),
            makeSession("e3", endpoint = "ep-uz-1", methodVersion = "perf-1.0.0")
        )
        val current = makeSession("e-now", endpoint = "ep-eu-2", methodVersion = "perf-1.1.0")

        val eval = PersonalBaselineEngine.evaluateAgainstBaseline(current, history)
        assertEquals(MethodComparability.PARTIALLY_COMPARABLE, eval.methodComparability)
        assertTrue(eval.notes.any { it.contains("ep-eu-2") })
        assertTrue(eval.notes.any { it.contains("perf-1.1.0") })
    }
}
