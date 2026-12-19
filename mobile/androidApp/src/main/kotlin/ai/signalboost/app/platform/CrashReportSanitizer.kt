package ai.signalboost.app.platform

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

/**
 * EPIC-01 / 16_DEVOPS_OBSERVABILITY.md (Sections 4-5): privacy-preserving,
 * local-only crash reporting.
 *
 * Reports NEVER leave the device (no network upload, no third-party SDK) and
 * MUST NOT contain tokens, credentials, exact location, stable hardware IDs,
 * user file paths, URLs, or personal data. Only the exception type, a redacted
 * message, and stack frames from our own package are retained.
 */
@Serializable
data class LocalCrashReport(
    val occurredAtIso: String,
    val appVersion: String,
    val exceptionType: String,
    val sanitizedMessage: String?,
    val appFrames: List<String>
)

object CrashReportSanitizer {

    private const val MAX_MESSAGE_LENGTH = 300
    private const val MAX_APP_FRAMES = 8
    private const val APP_PACKAGE_PREFIX = "ai.signalboost"

    private val json = Json { ignoreUnknownKeys = true }

    // 16_DEVOPS_OBSERVABILITY.md Section 5 "Never log" patterns.
    private val redactionPatterns: List<Pair<Regex, String>> = listOf(
        Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+") to "[TOKEN]",
        Regex("(?<![A-Za-z0-9_])(?:AIza[0-9A-Za-z_-]{8,}|sk-(?:proj-|live-|test-)?[0-9A-Za-z_-]{12,})") to "[API_KEY]",
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}") to "[EMAIL]",
        Regex("https?://\\S+") to "[URL]",
        Regex("[A-Za-z]:\\\\Users\\\\[^\\\\\\s]+") to "[USER_DIR]",
        Regex("/data/user/\\d+/[A-Za-z0-9_.]+") to "[APP_DIR]",
        Regex("/storage/emulated/\\d+/\\S+") to "[EXTERNAL_STORAGE]"
    )

    fun sanitize(
        throwable: Throwable,
        appVersion: String,
        occurredAtIso: String = Instant.now().toString()
    ): LocalCrashReport {
        val appFrames = throwable.stackTrace
            .asSequence()
            .filter { it.className.startsWith(APP_PACKAGE_PREFIX) }
            .take(MAX_APP_FRAMES)
            .map { "${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})" }
            .toList()

        return LocalCrashReport(
            occurredAtIso = occurredAtIso,
            appVersion = appVersion,
            exceptionType = throwable.javaClass.simpleName.ifBlank { "UnknownException" },
            sanitizedMessage = throwable.message?.let { redactAndTruncate(it) },
            appFrames = appFrames
        )
    }

    fun redactAndTruncate(raw: String): String {
        var text = raw
        redactionPatterns.forEach { (pattern, replacement) ->
            text = pattern.replace(text, replacement)
        }
        return if (text.length > MAX_MESSAGE_LENGTH) {
            text.take(MAX_MESSAGE_LENGTH) + "…"
        } else {
            text
        }
    }

    fun toJsonLine(report: LocalCrashReport): String = json.encodeToString(report)

    fun fromJsonLine(line: String): LocalCrashReport? = try {
        json.decodeFromString<LocalCrashReport>(line)
    } catch (_: Throwable) {
        null
    }
}
