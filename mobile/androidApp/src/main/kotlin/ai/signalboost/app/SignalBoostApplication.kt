package ai.signalboost.app

import android.app.Application
import ai.signalboost.app.platform.CrashReportSanitizer
import ai.signalboost.app.platform.LocalCrashReportStore

/**
 * Installs the privacy-preserving local crash handler (EPIC-01). A sanitized
 * report is written to app-private storage and the crash is then delegated to
 * the previously installed handler (platform default). No network upload.
 */
class SignalBoostApplication : Application() {

    lateinit var crashReportStore: LocalCrashReportStore
        private set

    override fun onCreate() {
        super.onCreate()
        crashReportStore = LocalCrashReportStore(this)
        installLocalCrashHandler()
    }

    private fun installLocalCrashHandler() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                crashReportStore.append(
                    CrashReportSanitizer.sanitize(
                        throwable = throwable,
                        appVersion = BuildConfig.VERSION_NAME
                    )
                )
            } catch (_: Throwable) {
                // Crash reporting must never mask or replace the original crash.
            }
            previousHandler?.uncaughtException(thread, throwable)
                ?: kotlin.system.exitProcess(10)
        }
    }
}
