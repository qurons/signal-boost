package ai.signalboost.app.platform

import android.content.Context
import java.io.File

/**
 * Local-only crash report persistence (EPIC-01). Reports are stored as JSON
 * lines in the app-private directory, capped at [MAX_REPORTS] entries with the
 * oldest trimmed first. The user can clear them at any time from Settings;
 * nothing is uploaded (local-first privacy, ADR-004).
 */
class LocalCrashReportStore(context: Context) {

    private val reportFile: File = File(context.filesDir, "local_crash_reports.jsonl")

    @Synchronized
    fun append(report: LocalCrashReport) {
        val existing = readLines()
        val updated = (existing + CrashReportSanitizer.toJsonLine(report)).takeLast(MAX_REPORTS)
        reportFile.writeText(updated.joinToString(separator = "\n", postfix = "\n"))
    }

    fun list(): List<LocalCrashReport> = readLines().mapNotNull(CrashReportSanitizer::fromJsonLine)

    fun count(): Int = readLines().size

    @Synchronized
    fun clear() {
        if (reportFile.exists()) {
            reportFile.delete()
        }
    }

    private fun readLines(): List<String> {
        if (!reportFile.exists()) return emptyList()
        return try {
            reportFile.readLines().filter { it.isNotBlank() }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    companion object {
        const val MAX_REPORTS = 20
    }
}
