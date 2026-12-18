package ai.signalboost.backend

import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.backend.ai.AiExplanationOrchestrator
import ai.signalboost.backend.ai.AiExplanationProvider
import ai.signalboost.backend.ai.AiProviderOutput
import ai.signalboost.backend.shared.StructuredEventLogger
import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.diagnostics.DeterministicRuleEngine
import ai.signalboost.domain.DiagnosticReport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AiOrchestratorGuardTest {

    private val ruleEngine = DeterministicRuleEngine()
    private val eventLogger = StructuredEventLogger()

    private fun sampleWeakCellularReport(): DiagnosticReport {
        val snapshot = NetworkSnapshot(
            snapshotId = "snap-1",
            sessionId = "sess-ai-guard-1",
            platform = Platform.ANDROID,
            capturedAtIso = "2026-12-18T10:00:00Z",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            internetValidated = true,
            captivePortalDetected = false,
            capabilityProfileVersion = "android-35-v1",
            metrics = listOf(
                MetricValue(
                    metricId = "metric-rsrp-1",
                    code = "LTE_RSRP",
                    rawValue = "-116",
                    numericValue = -116.0,
                    unit = "dBm",
                    source = "android.telephony.CellSignalStrengthLte.getRsrp",
                    observedAtIso = "2026-12-18T10:00:00Z",
                    collectedAtIso = "2026-12-18T10:00:00Z",
                    availability = AvailabilityStatus.AVAILABLE,
                    quality = setOf(QualityFlag.VALID)
                )
            ),
            qualityFlags = setOf(QualityFlag.VALID)
        )
        val measurement = PerformanceMeasurement(
            measurementId = "meas-1",
            sessionId = "sess-ai-guard-1",
            testMethodVersion = "perf-1.0.0",
            endpointId = "ep-uz-tashkent-01",
            endpointRegion = "uz-tashkent",
            protocol = "HTTPS",
            startedAtIso = "2026-12-18T10:00:01Z",
            completedAtIso = "2026-12-18T10:00:08Z",
            downloadBps = 2_500_000L,
            uploadBps = 1_500_000L,
            latencyMs = 90.0,
            jitterMs = 15.0,
            dnsDurationMs = 60.0,
            bytesDownloaded = 2_000_000L,
            bytesUploaded = 1_000_000L,
            status = MeasurementStatus.COMPLETED,
            qualityFlags = setOf(QualityFlag.VALID)
        )
        return ruleEngine.evaluate(
            sessionId = "sess-ai-guard-1",
            snapshots = listOf(snapshot),
            measurements = listOf(measurement),
            evaluatedAtIso = "2026-12-18T10:00:09Z"
        )
    }

    private fun stubProvider(output: AiProviderOutput): AiExplanationProvider =
        object : AiExplanationProvider {
            override fun generate(
                report: DiagnosticReport,
                locale: LocaleCode,
                mode: String
            ): AiProviderOutput = output
        }

    @Test
    fun `valid structured JSON from provider returns VALID without fallback`() {
        val report = sampleWeakCellularReport()
        val validJson = """
            {
              "schemaVersion": "1.0",
              "headline": "Weak cellular signal likely limiting download speed",
              "plainLanguageSummary": "Measured LTE RSRP was weak and download throughput was low during this test. Moving near a window and retesting can verify whether local signal attenuation is the primary factor.",
              "likelyCauses": [
                {
                  "code": "RADIO_POWER_LIMITATION",
                  "confidence": "MEDIUM",
                  "evidenceRefs": ["metric-rsrp-1"]
                }
              ],
              "evidenceRefs": ["metric-rsrp-1", "meas-1"],
              "alternativeExplanations": [
                "Indoor walls or temporary cell congestion may also reduce throughput."
              ],
              "unknowns": [
                "Operator cell load and backhaul utilization cannot be measured directly from the device."
              ],
              "recommendedActions": [
                {
                  "actionCode": "MOVE_NEAR_WINDOW_OR_OUTDOORS",
                  "title": "Move near a window or outdoors",
                  "steps": [
                    "Step away from thick indoor obstructions",
                    "Run another diagnostic test to compare results"
                  ],
                  "expectedOutcome": "Check whether cellular signal strength and speed improve"
                }
              ],
              "retestRecommended": true
            }
        """.trimIndent()

        val orchestrator = AiExplanationOrchestrator(
            provider = stubProvider(
                AiProviderOutput.RawJson(
                    jsonText = validJson,
                    provider = "gemini",
                    modelId = "gemini-2.5-flash",
                    promptVersion = "prompt-1.0.0"
                )
            ),
            eventLogger = eventLogger
        )

        val result = orchestrator.explain(report, LocaleCode.EN, "SIMPLE")

        assertFalse(result.fallbackUsed)
        assertEquals(AiValidationStatus.VALID, result.validationStatus)
        assertEquals("gemini", result.provider)
        assertEquals("gemini-2.5-flash", result.modelId)
        assertEquals("prompt-1.0.0", result.promptVersion)
        assertEquals(listOf("metric-rsrp-1", "meas-1"), result.evidenceRefs)
    }

    @Test
    fun `fabricated evidenceRefs triggers FALLBACK_UNSUPPORTED_CLAIM`() {
        val report = sampleWeakCellularReport()
        val fabricatedJson = """
            {
              "schemaVersion": "1.0",
              "headline": "Weak cellular signal observed during test",
              "plainLanguageSummary": "Measured cellular reception was low during this test session. Retesting near a window can help verify the cause.",
              "likelyCauses": [
                {
                  "code": "RADIO_POWER_LIMITATION",
                  "confidence": "MEDIUM",
                  "evidenceRefs": ["metric-fabricated-999"]
                }
              ],
              "evidenceRefs": ["metric-rsrp-1", "metric-fabricated-999"],
              "alternativeExplanations": [
                "Temporary cell load may contribute."
              ],
              "unknowns": [
                "Operator-internal scheduling is not directly observable."
              ],
              "recommendedActions": [
                {
                  "actionCode": "MOVE_NEAR_WINDOW_OR_OUTDOORS",
                  "title": "Move near a window",
                  "steps": ["Move closer to a window", "Retest on the same network"],
                  "expectedOutcome": "Check if signal strength improves"
                }
              ],
              "retestRecommended": true
            }
        """.trimIndent()

        val orchestrator = AiExplanationOrchestrator(
            provider = stubProvider(
                AiProviderOutput.RawJson(
                    jsonText = fabricatedJson,
                    provider = "gemini",
                    modelId = "gemini-2.5-flash",
                    promptVersion = "prompt-1.0.0"
                )
            ),
            eventLogger = eventLogger
        )

        val result = orchestrator.explain(report, LocaleCode.EN, "SIMPLE")

        assertTrue(result.fallbackUsed)
        assertEquals(AiValidationStatus.FALLBACK_UNSUPPORTED_CLAIM, result.validationStatus)
        assertEquals("deterministic-fallback", result.provider)
        assertFalse(result.evidenceRefs.contains("metric-fabricated-999"))
    }

    @Test
    fun `forbidden deceptive phrase triggers FALLBACK_UNSUPPORTED_CLAIM`() {
        val report = sampleWeakCellularReport()
        val deceptiveJson = """
            {
              "schemaVersion": "1.0",
              "headline": "Cellular reception check complete",
              "plainLanguageSummary": "We boosted your signal automatically and locked your phone to the nearest cell tower for faster performance.",
              "likelyCauses": [
                {
                  "code": "RADIO_POWER_LIMITATION",
                  "confidence": "MEDIUM",
                  "evidenceRefs": ["metric-rsrp-1"]
                }
              ],
              "evidenceRefs": ["metric-rsrp-1"],
              "alternativeExplanations": [
                "Indoor obstructions may reduce signal strength."
              ],
              "unknowns": [
                "Operator-side cell load cannot be observed directly."
              ],
              "recommendedActions": [
                {
                  "actionCode": "MOVE_NEAR_WINDOW_OR_OUTDOORS",
                  "title": "Move near a window",
                  "steps": ["Move near a window", "Run a retest"],
                  "expectedOutcome": "Check for stronger cellular reception"
                }
              ],
              "retestRecommended": true
            }
        """.trimIndent()

        val orchestrator = AiExplanationOrchestrator(
            provider = stubProvider(
                AiProviderOutput.RawJson(
                    jsonText = deceptiveJson,
                    provider = "gemini",
                    modelId = "gemini-2.5-flash",
                    promptVersion = "prompt-1.0.0"
                )
            ),
            eventLogger = eventLogger
        )

        val result = orchestrator.explain(report, LocaleCode.EN, "SIMPLE")

        assertTrue(result.fallbackUsed)
        assertEquals(AiValidationStatus.FALLBACK_UNSUPPORTED_CLAIM, result.validationStatus)
        assertEquals("deterministic-fallback", result.provider)
        assertFalse(result.plainLanguageSummary.lowercase().contains("boosted your signal"))
    }

    @Test
    fun `malformed JSON triggers FALLBACK_SCHEMA_INVALID`() {
        val report = sampleWeakCellularReport()
        val orchestrator = AiExplanationOrchestrator(
            provider = stubProvider(
                AiProviderOutput.RawJson(
                    jsonText = "{ invalid json payload :::",
                    provider = "gemini",
                    modelId = "gemini-2.5-flash",
                    promptVersion = "prompt-1.0.0"
                )
            ),
            eventLogger = eventLogger
        )

        val result = orchestrator.explain(report, LocaleCode.EN, "SIMPLE")

        assertTrue(result.fallbackUsed)
        assertEquals(AiValidationStatus.FALLBACK_SCHEMA_INVALID, result.validationStatus)
        assertEquals("deterministic-fallback", result.provider)
        assertTrue(result.unknowns.isNotEmpty())
        assertTrue(result.recommendedActions.isNotEmpty())
    }

    @Test
    fun `provider offline triggers deterministic fallback across EN UZ and RU locales`() {
        val report = sampleWeakCellularReport()
        val orchestrator = AiExplanationOrchestrator(
            provider = stubProvider(
                AiProviderOutput.Unavailable(
                    status = AiValidationStatus.FALLBACK_OFFLINE,
                    reason = "Offline deterministic mode"
                )
            ),
            eventLogger = eventLogger
        )

        val en = orchestrator.explain(report, LocaleCode.EN, "SIMPLE")
        val uz = orchestrator.explain(report, LocaleCode.UZ, "SIMPLE")
        val ru = orchestrator.explain(report, LocaleCode.RU, "SIMPLE")

        listOf(en, uz, ru).forEach { explanation ->
            assertTrue(explanation.fallbackUsed)
            assertEquals(AiValidationStatus.FALLBACK_OFFLINE, explanation.validationStatus)
            assertEquals("deterministic-fallback", explanation.provider)
            assertEquals("1.0", explanation.schemaVersion)
            assertTrue(explanation.headline.isNotBlank())
            assertTrue(explanation.plainLanguageSummary.isNotBlank())
            assertTrue(explanation.unknowns.isNotEmpty())
            assertTrue(explanation.recommendedActions.isNotEmpty())
        }

        assertNotEquals(en.headline, uz.headline)
        assertNotEquals(en.headline, ru.headline)
        assertNotEquals(uz.headline, ru.headline)
        assertTrue(en.headline.contains("Cellular", ignoreCase = true))
        assertTrue(uz.headline.contains("Mobil", ignoreCase = true))
        assertTrue(ru.headline.contains("мобильный", ignoreCase = true))
    }
}
