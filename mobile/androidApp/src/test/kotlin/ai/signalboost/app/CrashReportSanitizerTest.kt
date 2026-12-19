package ai.signalboost.app

import ai.signalboost.app.platform.CrashReportSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EPIC-01 privacy gate for local crash reporting: reports must never contain
 * tokens, API keys, emails, URLs, or user file paths (16 Sec 5), must keep
 * only app-package frames, and must survive JSON round trips.
 */
class CrashReportSanitizerTest {

    @Test
    fun redactsBearerTokensApiKeysEmailsUrlsAndUserPaths() {
        val raw = "Auth failed for Bearer abc.def-ghi_123 with key AIzaSyD4iE2vWk9xYz " +
            "and sk-proj-abcdefgh12345678 for user bob@example.com " +
            "at https://api.example.com/v1/secret?token=zzz " +
            "path C:\\Users\\john.doe\\AppData and /data/user/0/ai.signalboost/files"

        val redacted = CrashReportSanitizer.redactAndTruncate(raw)

        assertFalse(redacted.contains("abc.def-ghi_123"))
        assertFalse(redacted.contains("AIzaSyD4iE2vWk9xYz"))
        assertFalse(redacted.contains("sk-proj-abcdefgh12345678"))
        assertFalse(redacted.contains("bob@example.com"))
        assertFalse(redacted.contains("api.example.com"))
        assertFalse(redacted.contains("john.doe"))
        assertFalse(redacted.contains("/data/user/0/ai.signalboost"))
        assertTrue(redacted.contains("[TOKEN]"))
        assertTrue(redacted.contains("[API_KEY]"))
        assertTrue(redacted.contains("[EMAIL]"))
        assertTrue(redacted.contains("[URL]"))
        assertTrue(redacted.contains("[USER_DIR]"))
        assertTrue(redacted.contains("[APP_DIR]"))
    }

    @Test
    fun truncatesOverlongMessages() {
        val redacted = CrashReportSanitizer.redactAndTruncate("x".repeat(1000))
        assertTrue(redacted.length <= 301)
        assertTrue(redacted.endsWith("…"))
    }

    @Test
    fun keepsOnlyAppPackageFramesAndCapsCount() {
        val throwable = IllegalStateException("boom")
        val report = CrashReportSanitizer.sanitize(
            throwable = throwable,
            appVersion = "0.1.0-mvp",
            occurredAtIso = "2026-12-19T00:00:00Z"
        )

        assertEquals("IllegalStateException", report.exceptionType)
        assertEquals("boom", report.sanitizedMessage)
        assertTrue(report.appFrames.size <= 8)
        assertTrue(report.appFrames.all { it.startsWith("ai.signalboost") })
        assertTrue(report.appFrames.any { it.contains("CrashReportSanitizerTest") })
    }

    @Test
    fun handlesNullMessageAndBlankExceptionName() {
        val report = CrashReportSanitizer.sanitize(
            throwable = Throwable(),
            appVersion = "0.1.0-mvp"
        )
        assertNull(report.sanitizedMessage)
        assertTrue(report.exceptionType.isNotBlank())
    }

    @Test
    fun jsonLineRoundTripsAndRejectsGarbage() {
        val report = CrashReportSanitizer.sanitize(
            throwable = RuntimeException("round trip"),
            appVersion = "0.1.0-mvp",
            occurredAtIso = "2026-12-19T00:00:00Z"
        )
        val line = CrashReportSanitizer.toJsonLine(report)
        assertFalse(line.contains('\n'))

        val parsed = CrashReportSanitizer.fromJsonLine(line)
        assertNotNull(parsed)
        assertEquals(report, parsed)
        assertNull(CrashReportSanitizer.fromJsonLine("{not json"))
    }
}
