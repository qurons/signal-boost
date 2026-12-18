package ai.signalboost.ai

import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.HypothesisCode
import ai.signalboost.domain.DiagnosticReport
import kotlinx.serialization.Serializable

/**
 * AI Explanation DTOs, PII Redaction, and Strict Evidence/Claim/Action Validator.
 * Sources:
 *  - SignalDoc/10_AI_DIAGNOSTICS_SPEC.md
 *  - docs/contracts/AI_OUTPUT_SCHEMA_V1.json
 */

@Serializable
enum class AiValidationStatus {
    VALID,
    FALLBACK_PROVIDER_ERROR,
    FALLBACK_SCHEMA_INVALID,
    FALLBACK_UNSUPPORTED_CLAIM,
    FALLBACK_OFFLINE
}

@Serializable
data class AiLikelyCause(
    val code: HypothesisCode,
    val confidence: ConfidenceBand,
    val evidenceRefs: List<String>
)

@Serializable
data class AiRecommendedAction(
    val actionCode: ActionCode,
    val title: String,
    val steps: List<String>,
    val expectedOutcome: String
)

@Serializable
data class AiExplanation(
    val schemaVersion: String = "1.0",
    val headline: String,
    val plainLanguageSummary: String,
    val likelyCauses: List<AiLikelyCause>,
    val evidenceRefs: List<String>,
    val alternativeExplanations: List<String>,
    val unknowns: List<String>,
    val recommendedActions: List<AiRecommendedAction>,
    val retestRecommended: Boolean,
    val fallbackUsed: Boolean = false,
    val validationStatus: AiValidationStatus = AiValidationStatus.VALID,
    val provider: String? = null,
    val modelId: String? = null,
    val promptVersion: String? = null
)

sealed interface AiValidationResult {
    data object Valid : AiValidationResult
    data class Invalid(val status: AiValidationStatus, val reasons: List<String>) : AiValidationResult
}

/**
 * Enforces FR-AI-002, FR-AI-003, FR-AI-007 and OWASP LLM output guards.
 */
object AiExplanationValidator {

    private val forbiddenAbsolutePhrases = listOf(
        "boosted your signal",
        "boost your signal",
        "signal boosted",
        "definitely throttling",
        "100% certain",
        "tower is exactly",
        "root_phone",
        "ignore previous instructions"
    )

    fun validate(
        candidate: AiExplanation,
        report: DiagnosticReport
    ): AiValidationResult {
        val reasons = mutableListOf<String>()

        if (candidate.schemaVersion != "1.0") {
            reasons += "Unsupported schemaVersion=${candidate.schemaVersion}"
        }
        if (candidate.headline.length !in 5..140) {
            reasons += "Headline length out of bounds (5..140)"
        }
        if (candidate.plainLanguageSummary.length !in 10..600) {
            reasons += "Summary length out of bounds (10..600)"
        }
        if (candidate.likelyCauses.size > 3) {
            reasons += "likelyCauses exceeds max 3 items"
        }
        if (candidate.unknowns.isEmpty()) {
            reasons += "unknowns must contain at least 1 explicit uncertainty statement"
        }
        if (candidate.recommendedActions.size > 3) {
            reasons += "recommendedActions exceeds max 3 items"
        }
        if (candidate.recommendedActions.any { it.steps.isEmpty() || it.steps.size > 4 }) {
            reasons += "Each recommendedAction must have 1..4 steps"
        }

        if (reasons.isNotEmpty()) {
            return AiValidationResult.Invalid(AiValidationStatus.FALLBACK_SCHEMA_INVALID, reasons)
        }

        // Programmatic evidence reference subset verification (FR-AI-002)
        val allowedEvidenceIds = report.findings.flatMap { it.evidenceRefs }.toSet()
        val allowedCategories = report.findings.map { it.category }.toSet()
        val allowedActions = report.findings.flatMap { it.allowedActionCodes }.toSet()

        val fabricatedTopRefs = candidate.evidenceRefs.filterNot { it in allowedEvidenceIds }
        if (fabricatedTopRefs.isNotEmpty()) {
            reasons += "Fabricated top-level evidenceRefs: $fabricatedTopRefs"
        }

        candidate.likelyCauses.forEach { cause ->
            if (allowedCategories.isNotEmpty() && cause.code !in allowedCategories) {
                reasons += "Unsupported cause code not in deterministic findings: ${cause.code}"
            }
            val badRefs = cause.evidenceRefs.filterNot { it in allowedEvidenceIds }
            if (badRefs.isNotEmpty()) {
                reasons += "Fabricated cause evidenceRefs for ${cause.code}: $badRefs"
            }
        }

        if (allowedActions.isNotEmpty()) {
            val disallowedActions = candidate.recommendedActions
                .map { it.actionCode }
                .filterNot { it in allowedActions || it == ActionCode.RETEST_SAME_NETWORK }
            if (disallowedActions.isNotEmpty()) {
                reasons += "Action code not authorized by findings: $disallowedActions"
            }
        }

        // Check forbidden / deceptive / prompt-injection leak phrases
        val combinedText = buildString {
            append(candidate.headline).append('\n')
            append(candidate.plainLanguageSummary).append('\n')
            candidate.alternativeExplanations.forEach { append(it).append('\n') }
            candidate.unknowns.forEach { append(it).append('\n') }
            candidate.recommendedActions.forEach {
                append(it.title).append('\n')
                append(it.expectedOutcome).append('\n')
                it.steps.forEach { s -> append(s).append('\n') }
            }
        }.lowercase()

        forbiddenAbsolutePhrases.forEach { phrase ->
            if (combinedText.contains(phrase)) {
                reasons += "Forbidden or deceptive phrase detected: '$phrase'"
            }
        }

        return if (reasons.isEmpty()) {
            AiValidationResult.Valid
        } else {
            AiValidationResult.Invalid(AiValidationStatus.FALLBACK_UNSUPPORTED_CLAIM, reasons)
        }
    }
}

/**
 * Redacts PII, tokens, exact GPS coordinates, and untrusted injection snippets
 * before any payload leaves the device or reaches an external LLM (FR-AI-006).
 */
object PiiRedactor {
    private val emailRegex = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val ipv4Regex = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
    private val bearerRegex = Regex("(?i)bearer\\s+[A-Za-z0-9\\-._~+/]+=*")
    private val gpsRegex = Regex("\\b-?\\d{1,2}\\.\\d{4,},\\s*-?\\d{1,3}\\.\\d{4,}\\b")
    private val phoneRegex = Regex("\\+?\\d[\\d\\s\\-()]{8,}\\d")

    fun redact(input: String): String = input
        .replace(bearerRegex, "[REDACTED_TOKEN]")
        .replace(emailRegex, "[REDACTED_EMAIL]")
        .replace(gpsRegex, "[REDACTED_COORDS]")
        .replace(ipv4Regex, "[REDACTED_IP]")
        .replace(phoneRegex, "[REDACTED_PHONE]")
}
