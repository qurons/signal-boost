package ai.signalboost.app

import ai.signalboost.ai.AiExplanationValidator
import ai.signalboost.ai.AiValidationResult
import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.app.platform.AndroidSignalNormalizer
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
}
