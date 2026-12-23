package ai.signalboost.app

import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.consent.ConsentRecord
import ai.signalboost.consent.ConsentStateMachine
import ai.signalboost.contracts.LocaleCode
import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

enum class UiMode {
    SIMPLE,
    PROFESSIONAL
}

/**
 * Local preference and granular consent persistence for Android MVP.
 * Enforces:
 *  - Simple Mode default (FR-UX-001)
 *  - Explicit locale choice EN / UZ / RU (NFR-I18N-001, ADR-010)
 *  - Granular purpose-specific ConsentStateMachine with CROWD_TELEMETRY default OFF (FR-CROWD-001)
 */
class AppPreferences(context: Context) {

    companion object {
        const val PREFS_NAME = "signalboost_mvp_prefs"
        const val POLICY_VERSION = "privacy-1.0.0"
        const val DEFAULT_BACKEND_BASE_URL = "https://signal.mosin.uz"

        private const val KEY_UI_MODE = "ui_mode"
        private const val KEY_LOCALE = "locale_tag"
        private const val KEY_PERM_EDU_DISMISSED = "perm_edu_dismissed"
        private const val KEY_CONSENTS_JSON = "consents_json"
        private const val KEY_BACKEND_BASE_URL = "backend_base_url"
        private const val KEY_CLOUD_AI_ENABLED = "cloud_ai_enabled"
        private const val KEY_DARK_THEME = "dark_theme_enabled"
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val consentMachine: ConsentStateMachine = loadConsentStateMachine()

    var uiMode: UiMode
        get() = when (prefs.getString(KEY_UI_MODE, UiMode.SIMPLE.name)) {
            UiMode.PROFESSIONAL.name -> UiMode.PROFESSIONAL
            else -> UiMode.SIMPLE
        }
        set(value) {
            prefs.edit().putString(KEY_UI_MODE, value.name).apply()
        }

    var localeCode: LocaleCode
        get() {
            val saved = prefs.getString(KEY_LOCALE, null)
            return if (saved != null) {
                LocaleCode.fromTag(saved)
            } else {
                LocaleCode.fromTag(java.util.Locale.getDefault().language)
            }
        }
        set(value) {
            prefs.edit().putString(KEY_LOCALE, value.tag).apply()
        }

    var permissionEducationDismissed: Boolean
        get() = prefs.getBoolean(KEY_PERM_EDU_DISMISSED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PERM_EDU_DISMISSED, value).apply()
        }

    var backendBaseUrl: String
        get() = prefs.getString(KEY_BACKEND_BASE_URL, DEFAULT_BACKEND_BASE_URL).orEmpty().trim()
        set(value) {
            prefs.edit().putString(KEY_BACKEND_BASE_URL, value.trim().trimEnd('/')).apply()
        }

    var cloudAiEnabled: Boolean
        get() = prefs.getBoolean(KEY_CLOUD_AI_ENABLED, false) &&
            consentMachine.isGranted(ConsentPurpose.AI_EXTERNAL_EXPLANATION)
        set(value) {
            val allowed = value && consentMachine.isGranted(ConsentPurpose.AI_EXTERNAL_EXPLANATION)
            prefs.edit().putBoolean(KEY_CLOUD_AI_ENABLED, allowed).apply()
        }

    var darkThemeEnabled: Boolean
        get() = prefs.getBoolean(KEY_DARK_THEME, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DARK_THEME, value).apply()
        }

    fun consentStateMachine(): ConsentStateMachine = consentMachine

    fun getAllConsents(): List<ConsentRecord> = consentMachine.getAll()

    fun isConsentGranted(purpose: ConsentPurpose): Boolean = consentMachine.isGranted(purpose)

    fun updateConsent(
        purpose: ConsentPurpose,
        granted: Boolean,
        timestampIso: String = Instant.now().toString()
    ): ConsentRecord {
        val updated = consentMachine.update(
            purpose = purpose,
            granted = granted,
            policyVersion = POLICY_VERSION,
            timestampIso = timestampIso
        )
        if (purpose == ConsentPurpose.AI_EXTERNAL_EXPLANATION && !granted) {
            prefs.edit().putBoolean(KEY_CLOUD_AI_ENABLED, false).apply()
        }
        persistConsents()
        return updated
    }

    fun withdrawAllOptional(timestampIso: String = Instant.now().toString()): List<ConsentRecord> {
        val updated = consentMachine.withdrawAllOptional(
            policyVersion = POLICY_VERSION,
            timestampIso = timestampIso
        )
        prefs.edit().putBoolean(KEY_CLOUD_AI_ENABLED, false).apply()
        persistConsents()
        return updated
    }

    private fun loadConsentStateMachine(): ConsentStateMachine {
        val machine = ConsentStateMachine(
            initialPolicyVersion = POLICY_VERSION,
            initialTimestampIso = Instant.now().toString()
        )
        val raw = prefs.getString(KEY_CONSENTS_JSON, null) ?: return machine
        val saved = runCatching { json.decodeFromString<List<ConsentRecord>>(raw) }.getOrNull()
            ?: return machine

        saved.forEach { rec ->
            if (!rec.granted && rec.withdrawnAtIso != null) {
                machine.update(
                    purpose = rec.purpose,
                    granted = true,
                    policyVersion = rec.policyVersion,
                    timestampIso = rec.recordedAtIso
                )
                machine.update(
                    purpose = rec.purpose,
                    granted = false,
                    policyVersion = rec.policyVersion,
                    timestampIso = rec.withdrawnAtIso!!
                )
            } else {
                machine.update(
                    purpose = rec.purpose,
                    granted = rec.granted,
                    policyVersion = rec.policyVersion,
                    timestampIso = rec.recordedAtIso
                )
            }
        }
        return machine
    }

    private fun persistConsents() {
        val serialized = json.encodeToString(consentMachine.getAll())
        prefs.edit().putString(KEY_CONSENTS_JSON, serialized).apply()
    }
}
