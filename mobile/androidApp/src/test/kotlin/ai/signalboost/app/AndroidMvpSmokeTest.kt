package ai.signalboost.app

import ai.signalboost.ai.AiExplanationValidator
import ai.signalboost.ai.AiValidationResult
import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.app.platform.AndroidSignalNormalizer
import ai.signalboost.app.platform.MeasurementEngineRunner
import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.consent.ConsentStateMachine
import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.HypothesisCode
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PLATFORM_UNAVAILABLE_INT
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.diagnostics.DeterministicFallbackExplainer
import ai.signalboost.diagnostics.DeterministicRuleEngine
import ai.signalboost.diagnostics.RetestComparisonEngine
import ai.signalboost.domain.ComparisonOutcome
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.MethodComparability
import ai.signalboost.domain.SessionStatus
import ai.signalboost.history.StoredSessionRecord
import ai.signalboost.measurement.MeasurementConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidMvpSmokeTest {

    @Test
    fun consentStateMachineDefaultsOptionalPurposesOffAndTracksWithdrawal() {
        val machine = ConsentStateMachine(
            initialPolicyVersion = "privacy-1.0.0",
            initialTimestampIso = "2026-12-18T10:00:00Z"
        )

        assertTrue(machine.isGranted(ConsentPurpose.LOCAL_DIAGNOSTICS))
        assertFalse(machine.isGranted(ConsentPurpose.CROWD_TELEMETRY))
        assertFalse(machine.isGranted(ConsentPurpose.CLOUD_HISTORY_SYNC))
        assertFalse(machine.isGranted(ConsentPurpose.AI_EXTERNAL_EXPLANATION))
        assertFalse(machine.isGranted(ConsentPurpose.OPTIONAL_ANALYTICS))

        val granted = machine.update(
            purpose = ConsentPurpose.CROWD_TELEMETRY,
            granted = true,
            policyVersion = "privacy-1.0.0",
            timestampIso = "2026-12-18T10:05:00Z"
        )
        assertTrue(granted.granted)
        assertNull(granted.withdrawnAtIso)

        val withdrawn = machine.update(
            purpose = ConsentPurpose.CROWD_TELEMETRY,
            granted = false,
            policyVersion = "privacy-1.0.0",
            timestampIso = "2026-12-18T10:06:00Z"
        )
        assertFalse(withdrawn.granted)
        assertEquals("2026-12-18T10:06:00Z", withdrawn.withdrawnAtIso)

        machine.withdrawAllOptional("privacy-1.0.0", "2026-12-18T10:07:00Z")
        assertTrue(machine.isGranted(ConsentPurpose.LOCAL_DIAGNOSTICS))
        assertFalse(machine.isGranted(ConsentPurpose.CROWD_TELEMETRY))
    }

    @Test
    fun normalizerNeverMapsUnavailableSentinelToZeroAndFlagsStaleRadio() {
        val unavailable = AndroidSignalNormalizer.normalizeIntMetric(
            metricId = "m-unavail",
            code = "LTE_RSRP",
            rawValue = PLATFORM_UNAVAILABLE_INT,
            unit = "dBm",
            source = "CellSignalStrengthLte.rsrp",
            collectedAtIso = "2026-12-18T12:00:00Z",
            observedAtIso = "2026-12-18T12:00:00Z",
            ageMs = 500L,
            validRange = -156..-20
        )
        assertNull(unavailable.numericValue)
        assertEquals(AvailabilityStatus.TEMPORARILY_UNAVAILABLE, unavailable.availability)

        val stale = AndroidSignalNormalizer.normalizeIntMetric(
            metricId = "m-stale",
            code = "LTE_RSRP",
            rawValue = -105,
            unit = "dBm",
            source = "CellSignalStrengthLte.rsrp",
            collectedAtIso = "2026-12-18T12:00:00Z",
            observedAtIso = "2026-12-18T11:59:40Z",
            ageMs = 20_000L,
            validRange = -156..-20
        )
        assertTrue(stale.quality.contains(QualityFlag.STALE_RADIO))
        assertFalse(stale.isFreshValidNumeric())
    }

    @Test
    fun ruleEngineAndFallbackExplainerProduceValidatedLocalizedOutputsInEnUzRu() {
        val engine = DeterministicRuleEngine()
        val snapshot = NetworkSnapshot(
            snapshotId = "snap-1",
            sessionId = "sess-1",
            platform = Platform.ANDROID,
            capturedAtIso = "2026-12-18T12:00:00Z",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            internetValidated = true,
            captivePortalDetected = false,
            capabilityProfileVersion = "android-cap-1.0.0",
            metrics = listOf(
                MetricValue(
                    metricId = "m-rsrp-1",
                    code = "LTE_RSRP",
                    rawValue = "-116",
                    numericValue = -116.0,
                    unit = "dBm",
                    source = "CellSignalStrengthLte.rsrp",
                    observedAtIso = "2026-12-18T12:00:00Z",
                    collectedAtIso = "2026-12-18T12:00:00Z",
                    availability = AvailabilityStatus.AVAILABLE,
                    quality = setOf(QualityFlag.VALID, QualityFlag.DEVICE_REPORTED)
                )
            )
        )
        val perf = PerformanceMeasurement(
            measurementId = "perf-1",
            sessionId = "sess-1",
            endpointId = "edge-cf-quick-1",
            endpointRegion = "global-anycast",
            startedAtIso = "2026-12-18T12:00:01Z",
            completedAtIso = "2026-12-18T12:00:04Z",
            downloadBps = 1_500_000L,
            latencyMs = 110.0,
            latencySampleCount = 5,
            jitterMs = 14.0,
            jitterMethod = "mean_abs_consecutive_diff_https_rtt",
            dnsDurationMs = 45.0,
            bytesDownloaded = 1_500_000L,
            status = MeasurementStatus.COMPLETED,
            qualityFlags = setOf(QualityFlag.VALID)
        )

        val report = engine.evaluate(
            sessionId = "sess-1",
            snapshots = listOf(snapshot),
            measurements = listOf(perf),
            evaluatedAtIso = "2026-12-18T12:00:05Z"
        )

        assertTrue(report.findings.any { it.category == HypothesisCode.RADIO_POWER_LIMITATION })
        assertTrue(report.findings.any { it.category == HypothesisCode.LOW_THROUGHPUT })
        assertTrue(report.unknowns.isNotEmpty())

        val explanations = LocaleCode.entries.associateWith { locale ->
            DeterministicFallbackExplainer.build(report, locale, AiValidationStatus.FALLBACK_OFFLINE)
        }

        explanations.forEach { (_, exp) ->
            assertTrue(exp.headline.isNotBlank())
            assertTrue(exp.plainLanguageSummary.isNotBlank())
            assertTrue(exp.unknowns.isNotEmpty())
            assertTrue(exp.recommendedActions.isNotEmpty())
            assertEquals(AiValidationResult.Valid, AiExplanationValidator.validate(exp, report))
        }

        assertNotEquals(explanations[LocaleCode.EN]!!.headline, explanations[LocaleCode.UZ]!!.headline)
        assertNotEquals(explanations[LocaleCode.EN]!!.headline, explanations[LocaleCode.RU]!!.headline)
        assertNotEquals(explanations[LocaleCode.UZ]!!.headline, explanations[LocaleCode.RU]!!.headline)
    }

    @Test
    fun missingPermissionRadioScoreRemainsNullAndRetestComparisonWorks() {
        val engine = DeterministicRuleEngine()
        val restrictedSnapshot = NetworkSnapshot(
            snapshotId = "snap-perm",
            sessionId = "sess-perm",
            platform = Platform.ANDROID,
            capturedAtIso = "2026-12-18T12:00:00Z",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.UNKNOWN,
            internetValidated = true,
            captivePortalDetected = false,
            capabilityProfileVersion = "android-cap-1.0.0",
            metrics = listOf(
                AndroidSignalNormalizer.unavailableMetric(
                    metricId = "m-rsrp-denied",
                    code = "LTE_RSRP",
                    unit = "dBm",
                    source = "TelephonyManager.allCellInfo",
                    collectedAtIso = "2026-12-18T12:00:00Z",
                    availability = AvailabilityStatus.PERMISSION_REQUIRED,
                    reason = "Optional ACCESS_FINE_LOCATION not granted."
                )
            )
        )
        val report = engine.evaluate(
            sessionId = "sess-perm",
            snapshots = listOf(restrictedSnapshot),
            measurements = emptyList(),
            evaluatedAtIso = "2026-12-18T12:00:01Z"
        )
        assertNull(report.componentScores.radioQuality)

        val baseline = DiagnosticSession(
            sessionId = "base-1",
            clientSessionId = "base-1",
            platform = Platform.ANDROID,
            appVersion = "0.1.0-mvp",
            osVersion = "Android 15",
            capabilityProfileVersion = "android-cap-1.0.0",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            startedAtIso = "2026-12-18T12:00:00Z",
            completedAtIso = "2026-12-18T12:00:05Z",
            status = SessionStatus.COMPLETED,
            measurements = listOf(
                PerformanceMeasurement(
                    measurementId = "p-base",
                    sessionId = "base-1",
                    endpointId = "edge-1",
                    endpointRegion = "eu",
                    startedAtIso = "2026-12-18T12:00:01Z",
                    completedAtIso = "2026-12-18T12:00:04Z",
                    downloadBps = 4_000_000L,
                    latencyMs = 140.0,
                    status = MeasurementStatus.COMPLETED
                )
            )
        )
        val retest = baseline.copy(
            sessionId = "retest-1",
            clientSessionId = "retest-1",
            measurements = listOf(
                baseline.measurements.first().copy(
                    measurementId = "p-retest",
                    sessionId = "retest-1",
                    downloadBps = 12_000_000L,
                    latencyMs = 70.0
                )
            )
        )

        val comparison = RetestComparisonEngine.compare(
            baseline = baseline,
            retest = retest,
            actionTakenCode = ActionCode.MOVE_NEAR_WINDOW_OR_OUTDOORS
        )
        assertEquals(MethodComparability.COMPARABLE, comparison.methodComparability)
        assertEquals(ComparisonOutcome.IMPROVED, comparison.outcome)
        assertNotNull(comparison.downloadDeltaPct)
        assertTrue(comparison.downloadDeltaPct!! > 100.0)
    }

    @Test
    fun personalBaselineCalculatorRequiresMinThreeSameTransportSessionsAndClassifiesCorrectly() {
        val wifiHistory = listOf(
            sampleRecord("w1", NetworkTransport.WIFI, downloadMbps = 10.0, latencyMs = 60.0, signalDbm = -72.0),
            sampleRecord("w2", NetworkTransport.WIFI, downloadMbps = 20.0, latencyMs = 40.0, signalDbm = -64.0),
            sampleRecord("w3", NetworkTransport.WIFI, downloadMbps = 30.0, latencyMs = 50.0, signalDbm = -68.0)
        )
        val cellRecords = listOf(
            sampleRecord("c1", NetworkTransport.CELLULAR, downloadMbps = 50.0, latencyMs = 30.0, signalDbm = -85.0),
            sampleRecord("c2", NetworkTransport.CELLULAR, downloadMbps = 60.0, latencyMs = 35.0, signalDbm = -88.0)
        )

        // Insufficient (< 3) on CELLULAR even when 3 WIFI sessions exist
        val insufficient = PersonalBaselineCalculator.compute(
            current = cellRecords.last(),
            history = wifiHistory + cellRecords
        )
        assertEquals(BaselineComparisonStatus.INSUFFICIENT_HISTORY, insufficient.status)
        assertEquals(2, insufficient.sampleCount)
        assertNull(insufficient.medianDownloadMbps)
        assertNull(insufficient.medianLatencyMs)
        assertNull(insufficient.medianSignalDbm)

        // Medians of wifiHistory: DL = 20.0 Mbps, RTT = 50.0 ms, RSSI = -68.0 dBm
        val aboveCurrent = sampleRecord("w4", NetworkTransport.WIFI, downloadMbps = 32.0, latencyMs = 25.0, signalDbm = -58.0)
        val above = PersonalBaselineCalculator.compute(aboveCurrent, wifiHistory + cellRecords)
        assertEquals(BaselineComparisonStatus.ABOVE_BASELINE, above.status)
        assertEquals(3, above.sampleCount)
        assertEquals(20.0, above.medianDownloadMbps!!, 0.001)
        assertEquals(50.0, above.medianLatencyMs!!, 0.001)
        assertEquals(-68.0, above.medianSignalDbm!!, 0.001)

        val nearCurrent = sampleRecord("w5", NetworkTransport.WIFI, downloadMbps = 21.0, latencyMs = 52.0, signalDbm = -67.0)
        val near = PersonalBaselineCalculator.compute(nearCurrent, wifiHistory)
        assertEquals(BaselineComparisonStatus.NEAR_BASELINE, near.status)

        val belowCurrent = sampleRecord("w6", NetworkTransport.WIFI, downloadMbps = 8.0, latencyMs = 110.0, signalDbm = -82.0)
        val below = PersonalBaselineCalculator.compute(belowCurrent, wifiHistory)
        assertEquals(BaselineComparisonStatus.BELOW_BASELINE, below.status)
    }

    @Test
    fun liveMonitorControllerEnforcesHardCapAndMinimumIntervalAndStopsCleanly() = runBlocking {
        // 1. Hard 60s cap & >= 2000ms interval enforcement (even when caller asks for 120s / 500ms)
        var fakeClockMs = 1_000L
        val sampleTimes = mutableListOf<Long>()
        val controller = LiveMonitorController(
            snapshotProvider = {
                sampleTimes += fakeClockMs
                sampleSnapshot("live-${sampleTimes.size}", NetworkTransport.WIFI, -65.0)
            },
            maxDurationMs = 120_000L,
            samplingIntervalMs = 500L,
            clockMs = { fakeClockMs },
            delayFn = { ms -> fakeClockMs += ms }
        )

        assertEquals(LiveMonitorController.ABSOLUTE_MAX_DURATION_MS, controller.effectiveMaxDurationMs)
        assertEquals(LiveMonitorController.MIN_SAMPLING_INTERVAL_MS, controller.effectiveSamplingIntervalMs)

        val job = controller.start(this)
        job.join()

        val finalState = controller.state.value
        assertFalse(finalState.isRunning)
        assertTrue(finalState.stoppedByCap)
        assertEquals(0, finalState.remainingSeconds)
        assertEquals(60, finalState.elapsedSeconds)
        assertEquals(30, finalState.sampleCount)
        assertEquals(30, sampleTimes.size)
        assertTrue(sampleTimes.last() - sampleTimes.first() < LiveMonitorController.ABSOLUTE_MAX_DURATION_MS)
        for (i in 1 until sampleTimes.size) {
            assertTrue(sampleTimes[i] - sampleTimes[i - 1] >= LiveMonitorController.MIN_SAMPLING_INTERVAL_MS)
        }

        // 2. Explicit stop() cancels mid-session cleanly after first sample and emits no further samples
        var stopClockMs = 0L
        val firstSampleTaken = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var stopSamples = 0
        val stoppable = LiveMonitorController(
            snapshotProvider = {
                stopSamples++
                firstSampleTaken.complete(Unit)
                sampleSnapshot("stop-$stopSamples", NetworkTransport.CELLULAR, -95.0)
            },
            maxDurationMs = 60_000L,
            samplingIntervalMs = 2_000L,
            clockMs = { stopClockMs },
            delayFn = { ms ->
                stopClockMs += ms
                gate.await()
            }
        )

        val stopJob = stoppable.start(this)
        firstSampleTaken.await()
        assertTrue(stoppable.isRunning)
        stoppable.stop()
        stopJob.join()

        val stoppedState = stoppable.state.value
        assertFalse(stoppedState.isRunning)
        assertFalse(stoppedState.stoppedByCap)
        assertEquals(1, stopSamples)
        assertEquals(1, stoppedState.sampleCount)
    }

    @Test
    fun lightweightMeasurementConfigRangeAndRunnerEndpointSelectionWork() {
        val range = MeasurementConfig.LIGHTWEIGHT.estimateDataUsageRangeMb()
        assertTrue(range.start >= 3.0)
        assertTrue(range.endInclusive > range.start)
        assertTrue(range.endInclusive <= 5.0)

        var customUrl = ""
        val runner = MeasurementEngineRunner(
            transportProvider = { NetworkTransport.WIFI },
            backendBaseUrlProvider = { customUrl },
            config = MeasurementConfig.LIGHTWEIGHT
        )

        assertEquals(range, runner.estimatedDataUsageRangeMb)
        assertTrue(runner.estimatedDataUsageLabel.contains("MB"))

        val primaryPlan = runner.buildPlan(excludeEndpointId = null)
        assertNotNull(primaryPlan)
        val secondaryPlan = runner.buildPlan(excludeEndpointId = primaryPlan!!.endpoint.endpointId)
        assertNotNull(secondaryPlan)
        assertNotEquals(primaryPlan.endpoint.endpointId, secondaryPlan!!.endpoint.endpointId)

        // Custom emulator backend URL takes primary slot while regional endpoint remains secondary
        customUrl = "http://10.0.2.2:8080/"
        val customPrimary = runner.buildPlan(excludeEndpointId = null)
        assertNotNull(customPrimary)
        assertEquals(MeasurementEngineRunner.CUSTOM_ENDPOINT_ID, customPrimary!!.endpoint.endpointId)
        assertEquals("http://10.0.2.2:8080/probe/rtt", customPrimary.endpoint.rttUrl())

        val customSecondary = runner.buildPlan(excludeEndpointId = customPrimary.endpoint.endpointId)
        assertNotNull(customSecondary)
        assertNotEquals(MeasurementEngineRunner.CUSTOM_ENDPOINT_ID, customSecondary!!.endpoint.endpointId)
    }

    private fun sampleSnapshot(
        sessionId: String,
        transport: NetworkTransport,
        signalDbm: Double
    ): NetworkSnapshot {
        val code = if (transport == NetworkTransport.WIFI) "WIFI_RSSI" else "LTE_RSRP"
        return NetworkSnapshot(
            snapshotId = "snap-$sessionId",
            sessionId = sessionId,
            platform = Platform.ANDROID,
            capturedAtIso = "2026-12-19T00:00:00Z",
            transport = transport,
            radioTechnology = if (transport == NetworkTransport.CELLULAR) RadioTechnology.LTE else null,
            internetValidated = true,
            captivePortalDetected = false,
            capabilityProfileVersion = "android-cap-1.0.0",
            metrics = listOf(
                MetricValue(
                    metricId = "m-$sessionId-sig",
                    code = code,
                    rawValue = signalDbm.toInt().toString(),
                    numericValue = signalDbm,
                    unit = "dBm",
                    source = "test",
                    observedAtIso = "2026-12-19T00:00:00Z",
                    collectedAtIso = "2026-12-19T00:00:00Z",
                    availability = AvailabilityStatus.AVAILABLE,
                    quality = setOf(QualityFlag.VALID, QualityFlag.DEVICE_REPORTED)
                )
            )
        )
    }

    private fun sampleRecord(
        sessionId: String,
        transport: NetworkTransport,
        downloadMbps: Double,
        latencyMs: Double,
        signalDbm: Double
    ): StoredSessionRecord = StoredSessionRecord(
        session = DiagnosticSession(
            sessionId = sessionId,
            clientSessionId = sessionId,
            platform = Platform.ANDROID,
            appVersion = "0.1.0-mvp",
            osVersion = "Android 15",
            capabilityProfileVersion = "android-cap-1.0.0",
            transport = transport,
            radioTechnology = if (transport == NetworkTransport.CELLULAR) RadioTechnology.LTE else null,
            startedAtIso = "2026-12-19T00:00:00Z",
            completedAtIso = "2026-12-19T00:00:05Z",
            status = SessionStatus.COMPLETED,
            snapshots = listOf(sampleSnapshot(sessionId, transport, signalDbm)),
            measurements = listOf(
                PerformanceMeasurement(
                    measurementId = "perf-$sessionId",
                    sessionId = sessionId,
                    endpointId = "ep-uz-tashkent-01",
                    endpointRegion = "uz-central",
                    startedAtIso = "2026-12-19T00:00:01Z",
                    completedAtIso = "2026-12-19T00:00:04Z",
                    downloadBps = (downloadMbps * 1_000_000.0).toLong(),
                    latencyMs = latencyMs,
                    latencySampleCount = 6,
                    status = MeasurementStatus.COMPLETED,
                    qualityFlags = setOf(QualityFlag.VALID)
                )
            )
        )
    )
}
