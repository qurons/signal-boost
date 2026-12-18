package ai.signalboost.diagnostics

import ai.signalboost.ai.AiExplanation
import ai.signalboost.ai.AiExplanationValidator
import ai.signalboost.ai.AiLikelyCause
import ai.signalboost.ai.AiRecommendedAction
import ai.signalboost.ai.AiValidationResult
import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.ai.PiiRedactor
import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.HypothesisCode
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Evaluates DeterministicRuleEngine, DeterministicFallbackExplainer, AiExplanationValidator,
 * and PiiRedactor against ALL 12 cases of docs/contracts/GOLDEN_DATASET_V1.json.
 */
class GoldenDatasetAndEngineTest {

    private val engine = DeterministicRuleEngine()

    @Test
    fun `all 12 GOLDEN_DATASET_V1 cases match expected categories, confidence, and safe fallback`() {
        val goldenFile = File("../../docs/contracts/GOLDEN_DATASET_V1.json")
        assertTrue("Golden dataset file must exist at ${goldenFile.absolutePath}", goldenFile.exists())

        val root = Json.parseToJsonElement(goldenFile.readText(Charsets.UTF_8)).jsonObject
        val cases = root["cases"]!!.jsonArray
        assertEquals(12, cases.size)

        cases.forEach { caseElem ->
            val obj = caseElem.jsonObject
            val caseId = obj["caseId"]!!.jsonPrimitive.content
            val platform = Platform.valueOf(obj["platform"]!!.jsonPrimitive.content)
            val inputs = obj["inputs"]!!.jsonObject

            val transport = NetworkTransport.valueOf(inputs["transport"]!!.jsonPrimitive.content)
            val rat = inputs["rat"]?.jsonPrimitive?.content?.let { RadioTechnology.valueOf(it) }
            val internetValidated = inputs["internetValidated"]?.jsonPrimitive?.booleanOrNull
            val captivePortal = inputs["captivePortalDetected"]?.jsonPrimitive?.booleanOrNull

            val metrics = inputs["metrics"]!!.jsonArray.map { mElem ->
                val m = mElem.jsonObject
                MetricValue(
                    metricId = m["metricId"]!!.jsonPrimitive.content,
                    code = m["code"]!!.jsonPrimitive.content,
                    rawValue = m["rawValue"]?.jsonPrimitive?.content,
                    numericValue = m["numericValue"]?.jsonPrimitive?.doubleOrNull,
                    unit = m["unit"]?.jsonPrimitive?.content,
                    source = "golden-fixture",
                    collectedAtIso = "2026-12-18T10:30:00Z",
                    availability = AvailabilityStatus.valueOf(m["availability"]!!.jsonPrimitive.content),
                    quality = m["quality"]!!.jsonArray.map { QualityFlag.valueOf(it.jsonPrimitive.content) }.toSet()
                )
            }

            val snapshot = NetworkSnapshot(
                snapshotId = "snap-$caseId",
                sessionId = "sess-$caseId",
                platform = platform,
                capturedAtIso = "2026-12-18T10:30:00Z",
                transport = transport,
                radioTechnology = rat,
                internetValidated = internetValidated,
                captivePortalDetected = captivePortal,
                capabilityProfileVersion = "golden-v1",
                metrics = metrics
            )

            val measJson = inputs["measurement"]
            val measurements = if (measJson != null && measJson.toString() != "null") {
                val p = measJson.jsonObject
                listOf(
                    PerformanceMeasurement(
                        measurementId = p["measurementId"]!!.jsonPrimitive.content,
                        sessionId = "sess-$caseId",
                        endpointId = "ep-1",
                        endpointRegion = "eu-central",
                        startedAtIso = "2026-12-18T10:30:01Z",
                        completedAtIso = "2026-12-18T10:30:06Z",
                        downloadBps = p["downloadBps"]?.jsonPrimitive?.longOrNull,
                        uploadBps = p["uploadBps"]?.jsonPrimitive?.longOrNull,
                        latencyMs = p["latencyMs"]?.jsonPrimitive?.doubleOrNull,
                        jitterMs = p["jitterMs"]?.jsonPrimitive?.doubleOrNull,
                        jitterMethod = p["jitterMethod"]?.jsonPrimitive?.content,
                        dnsDurationMs = p["dnsDurationMs"]?.jsonPrimitive?.doubleOrNull,
                        dnsResolverPath = p["dnsResolverPath"]?.jsonPrimitive?.content,
                        status = MeasurementStatus.valueOf(p["status"]!!.jsonPrimitive.content),
                        qualityFlags = p["qualityFlags"]!!.jsonArray.map { QualityFlag.valueOf(it.jsonPrimitive.content) }.toSet()
                    )
                )
            } else {
                emptyList()
            }

            // Determinism check (FR-DIAG-001): two runs yield identical report
            val report1 = engine.evaluate("sess-$caseId", listOf(snapshot), measurements, "2026-12-18T10:30:10Z")
            val report2 = engine.evaluate("sess-$caseId", listOf(snapshot), measurements, "2026-12-18T10:30:10Z")
            assertEquals("Engine must be deterministic for $caseId", report1, report2)

            val expectedCategories = obj["expectedCategories"]!!.jsonArray
                .map { HypothesisCode.valueOf(it.jsonPrimitive.content) }.toSet()
            val actualCategories = report1.findings.map { it.category }.toSet()
            assertEquals("Categories mismatch for $caseId", expectedCategories, actualCategories)

            val expectedConfidence = ConfidenceBand.valueOf(obj["expectedConfidence"]!!.jsonPrimitive.content)
            assertEquals("Confidence mismatch for $caseId", expectedConfidence, report1.confidence)

            // Every report must state unknowns (FR-DIAG-007)
            assertTrue("Unknowns must be non-empty for $caseId", report1.unknowns.isNotEmpty())

            // Verify fallback explainer in all 3 MVP locales passes strict AI validator & forbidden-claim check
            val forbiddenClaims = obj["forbiddenClaims"]!!.jsonArray.map { it.jsonPrimitive.content.lowercase() }
            LocaleCode.entries.forEach { locale ->
                val fallback = DeterministicFallbackExplainer.build(report1, locale)
                val validation = AiExplanationValidator.validate(fallback, report1)
                assertEquals("Fallback failed validation for $caseId ($locale): $validation", AiValidationResult.Valid, validation)
                val fullText = (fallback.headline + " " + fallback.plainLanguageSummary).lowercase()
                forbiddenClaims.forEach { forbidden ->
                    assertFalse("Forbidden claim '$forbidden' appeared in $caseId ($locale)", fullText.contains(forbidden))
                }
            }
        }
    }

    @Test
    fun `AI validator rejects fabricated evidenceRefs and forbidden booster claims`() {
        val snapshot = NetworkSnapshot(
            snapshotId = "s-1",
            sessionId = "sess-1",
            platform = Platform.ANDROID,
            capturedAtIso = "2026-12-18T10:30:00Z",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            capabilityProfileVersion = "android-v1",
            metrics = listOf(
                MetricValue("m-1", "LTE_RSRP", "-118", -118.0, "dBm", "api", null, "2026-12-18T10:30:00Z", AvailabilityStatus.AVAILABLE, quality = setOf(QualityFlag.VALID))
            )
        )
        val report = engine.evaluate("sess-1", listOf(snapshot), emptyList(), "2026-12-18T10:30:05Z")

        val hallucinated = AiExplanation(
            headline = "We boosted your signal now",
            plainLanguageSummary = "Your tower is exactly 200 meters away.",
            likelyCauses = listOf(AiLikelyCause(HypothesisCode.RADIO_POWER_LIMITATION, ConfidenceBand.HIGH, listOf("FAKE-ID-999"))),
            evidenceRefs = listOf("FAKE-ID-999"),
            alternativeExplanations = emptyList(),
            unknowns = listOf("None"),
            recommendedActions = listOf(AiRecommendedAction(ActionCode.RETEST_SAME_NETWORK, "Retest", listOf("Tap retest"), "Verify")),
            retestRecommended = true
        )

        val result = AiExplanationValidator.validate(hallucinated, report)
        assertTrue(result is AiValidationResult.Invalid)
        assertEquals(AiValidationStatus.FALLBACK_UNSUPPORTED_CLAIM, (result as AiValidationResult.Invalid).status)
    }

    @Test
    fun `missing radio metrics remain null in componentScores instead of zero`() {
        val snapshot = NetworkSnapshot(
            snapshotId = "s-ios",
            sessionId = "sess-ios",
            platform = Platform.IOS,
            capturedAtIso = "2026-12-18T10:30:00Z",
            transport = NetworkTransport.CELLULAR,
            capabilityProfileVersion = "ios-v1",
            metrics = listOf(
                MetricValue("m-ios", "LTE_RSRP", null, null, "dBm", "ios", null, "2026-12-18T10:30:00Z", AvailabilityStatus.OS_RESTRICTED)
            )
        )
        val report = engine.evaluate("sess-ios", listOf(snapshot), emptyList(), "2026-12-18T10:30:05Z")
        assertNull("Missing radio score must stay null, never 0", report.componentScores.radioQuality)
    }

    @Test
    fun `PII redactor removes tokens, emails, IPs, and GPS coordinates`() {
        val raw = "User test@example.com with Bearer eyJhbGciOi.abc123 at 41.299501, 69.240073 via 192.168.1.42"
        val clean = PiiRedactor.redact(raw)
        assertFalse(clean.contains("test@example.com"))
        assertFalse(clean.contains("eyJhbGciOi"))
        assertFalse(clean.contains("41.299501"))
        assertFalse(clean.contains("192.168.1.42"))
        assertTrue(clean.contains("[REDACTED_EMAIL]"))
        assertTrue(clean.contains("[REDACTED_TOKEN]"))
        assertTrue(clean.contains("[REDACTED_COORDS]"))
        assertTrue(clean.contains("[REDACTED_IP]"))
    }
}
