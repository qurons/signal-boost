package ai.signalboost.app

import ai.signalboost.ai.AiExplanation
import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.ai.PiiRedactor
import ai.signalboost.app.platform.AndroidKeystoreTokenStore
import ai.signalboost.app.platform.AndroidNetworkCollector
import ai.signalboost.app.platform.MeasurementEngineRunner
import ai.signalboost.app.platform.ProbeStep
import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.consent.ConsentRecord
import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.OverallStatus
import ai.signalboost.diagnostics.DeterministicFallbackExplainer
import ai.signalboost.diagnostics.MultiEndpointVerdict
import ai.signalboost.domain.ComparisonOutcome
import ai.signalboost.domain.DiagnosticReport
import ai.signalboost.domain.RetestComparison
import ai.signalboost.history.FileJsonHistoryRepository
import ai.signalboost.history.StoredSessionRecord
import ai.signalboost.measurement.MeasurementConfig
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ai.signalboost.app.ui.FutureDrawables
import ai.signalboost.app.ui.FuturePalette
import ai.signalboost.app.ui.ScoreRingView
import ai.signalboost.app.ui.SignalChartView
import java.io.File
import java.util.Locale

private enum class MainTab { HOME, DIAGNOSE, HISTORY, SETTINGS, ASSISTANT }

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_OPTIONAL_RADIO_PERMS = 1001
        private const val STATE_SELECTED_TAB = "selected_tab"
        private const val STATE_TECH_EXPANDED = "tech_expanded"
    }

    private val palette: FuturePalette
        get() = if (::preferences.isInitialized && !preferences.darkThemeEnabled) {
            FuturePalette.LIGHT
        } else {
            FuturePalette.DARK
        }

    private val COLOR_BG: String get() = palette.bg
    private val COLOR_CARD: String get() = palette.surface
    private val COLOR_SURFACE2: String get() = palette.surface2
    private val COLOR_BORDER: String get() = palette.line
    private val COLOR_TEXT_PRIMARY: String get() = palette.textPrimary
    private val COLOR_TEXT_SECONDARY: String get() = palette.textMuted
    private val COLOR_PRIMARY: String get() = palette.accent
    private val COLOR_ACCENT: String get() = palette.violet
    private val COLOR_DANGER: String get() = palette.red
    private val COLOR_WARN_BG: String get() = palette.yellowSoft
    private val COLOR_WARN_TEXT: String get() = palette.yellow
    private val COLOR_OK_BG: String get() = palette.greenSoft
    private val COLOR_OK_TEXT: String get() = palette.green
    private val COLOR_BAD_BG: String get() = palette.redSoft
    private val COLOR_BAD_TEXT: String get() = palette.red
    private val COLOR_INFO_BG: String get() = palette.infoSoft
    private val COLOR_INFO_TEXT: String get() = palette.infoText

    private lateinit var preferences: AppPreferences
    private lateinit var networkCollector: AndroidNetworkCollector
    private lateinit var historyRepository: FileJsonHistoryRepository
    private lateinit var tokenStore: AndroidKeystoreTokenStore
    private lateinit var orchestrator: DeviceDiagnosticOrchestrator
    private lateinit var liveMonitor: LiveMonitorController

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prettyJson = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private var currentTab: MainTab = MainTab.HOME
    private var currentStep: ProbeStep = ProbeStep.IDLE
    private var isDiagnosing: Boolean = false
    private var lastCancelled: Boolean = false
    private var techDetailsExpanded: Boolean = false
    private var activeJob: Job? = null

    private var activeRecord: StoredSessionRecord? = null
    private var cachedHistory: List<StoredSessionRecord> = emptyList()
    private var liveMonitorState: LiveMonitorState = LiveMonitorState()
    private val liveSignalSeries: MutableList<Float> = mutableListOf()
    private val assistantMessages: MutableList<AssistantMessage> = mutableListOf()

    private var liveStatusText: TextView? = null
    private var liveSnapshotText: TextView? = null
    private var liveToggleBtn: Button? = null
    private var liveChartView: SignalChartView? = null

    private lateinit var contentContainer: LinearLayout
    private lateinit var navButtons: Map<MainTab, Button>

    override fun attachBaseContext(newBase: Context) {
        val prefs = newBase.getSharedPreferences(AppPreferences.PREFS_NAME, Context.MODE_PRIVATE)
        val savedTag = prefs.getString("locale_tag", null)
        val systemLang = newBase.resources.configuration.locales[0]?.language
        val localeTag = LocaleCode.fromTag(savedTag ?: systemLang).tag
        val locale = Locale.forLanguageTag(localeTag)
        Locale.setDefault(locale)
        val config = Configuration(newBase.resources.configuration)
        config.setLocale(locale)
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        preferences = AppPreferences(this)
        networkCollector = AndroidNetworkCollector(this)
        historyRepository = FileJsonHistoryRepository(File(filesDir, "sessions.json"))
        tokenStore = AndroidKeystoreTokenStore(this)
        val probeRunner = MeasurementEngineRunner(
            transportProvider = { networkCollector.currentTransport() },
            backendBaseUrlProvider = { preferences.backendBaseUrl },
            config = MeasurementConfig.LIGHTWEIGHT
        )
        orchestrator = DeviceDiagnosticOrchestrator(
            networkCollector = networkCollector,
            probeRunner = probeRunner,
            historyRepository = historyRepository,
            consentStateMachine = preferences.consentStateMachine(),
            tokenStore = tokenStore,
            backendBaseUrlProvider = { preferences.backendBaseUrl },
            cloudAiEnabledProvider = { preferences.cloudAiEnabled }
        )
        liveMonitor = LiveMonitorController(
            snapshotProvider = { networkCollector.collectSnapshot(sessionId = "live-monitor") }
        )

        if (savedInstanceState != null) {
            currentTab = runCatching {
                MainTab.valueOf(savedInstanceState.getString(STATE_SELECTED_TAB, MainTab.HOME.name))
            }.getOrDefault(MainTab.HOME)
            techDetailsExpanded = savedInstanceState.getBoolean(STATE_TECH_EXPANDED, false)
        }

        title = getString(R.string.app_name)
        setContentView(buildRootLayout())
        loadHistoryAsync()
        renderCurrentTab()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SELECTED_TAB, currentTab.name)
        outState.putBoolean(STATE_TECH_EXPANDED, techDetailsExpanded)
    }

    override fun onStop() {
        super.onStop()
        if (::liveMonitor.isInitialized && liveMonitor.isRunning) {
            liveMonitor.stop()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::liveMonitor.isInitialized) {
            liveMonitor.stop()
        }
        activeJob?.cancel()
        activityScope.cancel()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_OPTIONAL_RADIO_PERMS) {
            renderCurrentTab()
        }
    }

    private fun buildRootLayout(): View {
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.parseColor(palette.bg)
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.parseColor(palette.navBg)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(COLOR_BG))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor(palette.bg))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        // Gradient brand logo badge (matching .logo in HTML)
        val logoBadge = TextView(this).apply {
            text = "⌁"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            background = FutureDrawables.logoGradient(this@MainActivity, 12)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(10)
            }
        }
        topBar.addView(logoBadge)

        val brandTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        brandTextCol.addView(
            TextView(this).apply {
                text = getString(R.string.app_name)
                setTextColor(Color.parseColor(COLOR_TEXT_PRIMARY))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.DEFAULT_BOLD
            }
        )
        brandTextCol.addView(
            TextView(this).apply {
                text = getString(R.string.brand_eyebrow)
                setTextColor(Color.parseColor(palette.accent))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.12f
            }
        )
        topBar.addView(brandTextCol)

        // Theme quick-toggle button (☼ / ☾)
        val themeToggleBtn = Button(this).apply {
            val isDark = palette.isDark
            text = if (isDark) "☼" else "☾"
            contentDescription = if (isDark) getString(R.string.settings_theme_light) else getString(R.string.settings_theme_dark)
            isAllCaps = false
            minWidth = dp(44)
            minimumWidth = dp(44)
            minHeight = dp(40)
            minimumHeight = dp(40)
            stateListAnimator = null
            setTextColor(Color.parseColor(COLOR_TEXT_PRIMARY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = FutureDrawables.rounded(this@MainActivity, palette.surface, palette.line, 11)
            setOnClickListener {
                preferences.darkThemeEnabled = !preferences.darkThemeEnabled
                recreate()
            }
        }
        topBar.addView(themeToggleBtn)
        root.addView(topBar)

        val topDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(Color.parseColor(COLOR_BORDER))
        }
        root.addView(topDivider)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isFillViewport = true
        }

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(20))
        }
        scrollView.addView(contentContainer)
        root.addView(scrollView)

        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(Color.parseColor(COLOR_BORDER))
        }
        root.addView(divider)

        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor(palette.navBg))
            setPadding(dp(6), dp(8), dp(6), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val tabs = listOf(
            MainTab.HOME to R.string.nav_home,
            MainTab.DIAGNOSE to R.string.nav_diagnose,
            MainTab.HISTORY to R.string.nav_history,
            MainTab.SETTINGS to R.string.nav_settings
        )
        val btnMap = linkedMapOf<MainTab, Button>()
        tabs.forEach { (tab, labelRes) ->
            val btn = Button(this).apply {
                text = getString(labelRes)
                isAllCaps = false
                minHeight = dp(48)
                minimumHeight = dp(48)
                stateListAnimator = null
                setPadding(dp(4), dp(8), dp(4), dp(8))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener { switchTab(tab) }
            }
            btnMap[tab] = btn
            navBar.addView(btn)
        }
        navButtons = btnMap
        root.addView(navBar)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            topBar.setPadding(
                dp(16) + bars.left,
                dp(12) + bars.top,
                dp(16) + bars.right,
                dp(12)
            )
            contentContainer.setPadding(
                dp(14) + bars.left,
                dp(14),
                dp(14) + bars.right,
                dp(20)
            )
            navBar.setPadding(
                dp(6) + bars.left,
                dp(8),
                dp(6) + bars.right,
                dp(8) + bars.bottom
            )
            windowInsets
        }

        updateNavBarStyles()
        return root
    }

    private fun switchTab(tab: MainTab) {
        currentTab = tab
        updateNavBarStyles()
        if (tab == MainTab.HISTORY) {
            loadHistoryAsync(renderOnDone = true)
        } else {
            renderCurrentTab()
        }
    }

    private fun updateNavBarStyles() {
        navButtons.forEach { (tab, button) ->
            val selected = tab == currentTab
            button.background = if (selected) {
                FutureDrawables.rounded(this, palette.accentSoft, palette.accent, 11)
            } else {
                FutureDrawables.rounded(this, palette.navBg, null, 11)
            }
            button.setTextColor(
                Color.parseColor(if (selected) palette.accent else palette.textMuted)
            )
            button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun renderCurrentTab() {
        liveStatusText = null
        liveSnapshotText = null
        liveToggleBtn = null
        liveChartView = null
        contentContainer.removeAllViews()
        when (currentTab) {
            MainTab.HOME -> renderHomeTab()
            MainTab.DIAGNOSE -> renderDiagnoseTab()
            MainTab.HISTORY -> renderHistoryTab()
            MainTab.SETTINGS -> renderSettingsTab()
            MainTab.ASSISTANT -> renderAssistantTab()
        }
    }

    // -------------------------------------------------------------------------
    // HOME TAB (Future Intelligence Dashboard)
    // -------------------------------------------------------------------------
    private fun renderHomeTab() {
        contentContainer.addView(sectionHeader(getString(R.string.home_title), getString(R.string.home_subtitle)))

        val capabilities = networkCollector.collectCapabilities()
        val snapshot = networkCollector.collectSnapshot(sessionId = "home-preview")
        val latest = activeRecord ?: cachedHistory.firstOrNull()
        val latestReport = latest?.session?.report

        // 1. Network Health Score Card (matching .score card in HTML)
        val healthCard = createCard()
        val healthTop = horizontalRow(topMarginDp = 0)
        healthTop.addView(
            cardTitle(getString(R.string.home_connection_card_title)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val statusPillText = when {
            latestReport != null -> "● ${latestReport.overallStatus.name}"
            snapshot.internetValidated == true -> "● ${snapshot.transport.name}"
            else -> "● ${snapshot.transport.name}"
        }
        val statusPillBg = when {
            latestReport?.overallStatus == OverallStatus.POOR -> COLOR_BAD_BG
            latestReport?.overallStatus == OverallStatus.DEGRADED -> COLOR_WARN_BG
            snapshot.internetValidated == true -> COLOR_OK_BG
            else -> COLOR_INFO_BG
        }
        val statusPillFg = when {
            latestReport?.overallStatus == OverallStatus.POOR -> COLOR_BAD_TEXT
            latestReport?.overallStatus == OverallStatus.DEGRADED -> COLOR_WARN_TEXT
            snapshot.internetValidated == true -> COLOR_OK_TEXT
            else -> palette.accent
        }
        healthTop.addView(pillLabel(statusPillText, statusPillBg, statusPillFg))
        healthCard.addView(healthTop)

        val scoreRow = horizontalRow(topMarginDp = 14)
        val scoreVal = latestReport?.componentScores?.let { sc ->
            listOfNotNull(sc.radioQuality, sc.internetPerformance, sc.stability, sc.dnsReachability)
                .takeIf { it.isNotEmpty() }
                ?.average()?.toInt()
        }
        val ring = ScoreRingView(this).apply {
            progress = when {
                scoreVal != null -> (scoreVal / 100f).coerceIn(0.08f, 1f)
                snapshot.internetValidated == true -> 0.82f
                else -> 0.35f
            }
            ringColor = Color.parseColor(statusPillFg)
            trackColor = Color.parseColor(palette.line)
            innerBgColor = Color.parseColor(palette.surface)
            primaryText = scoreVal?.toString() ?: snapshot.transport.name
            secondaryText = if (scoreVal != null) "/ 100" else (snapshot.radioTechnology?.name ?: "LIVE")
            primaryTextColor = Color.parseColor(COLOR_TEXT_PRIMARY)
            secondaryTextColor = Color.parseColor(COLOR_TEXT_SECONDARY)
            layoutParams = LinearLayout.LayoutParams(dp(106), dp(106)).apply {
                marginEnd = dp(16)
            }
        }
        scoreRow.addView(ring)

        val scoreInfoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        scoreInfoCol.addView(
            bodyText(
                if (snapshot.internetValidated == true) {
                    "${snapshot.transport.name} • ${getString(R.string.home_yes)}"
                } else {
                    snapshot.transport.name
                },
                sizeSp = 17f,
                bold = true
            )
        )
        scoreInfoCol.addView(
            bodyText(
                "${getString(R.string.home_radio_tech_label)}: ${snapshot.radioTechnology?.name ?: getString(R.string.home_unknown)}\n" +
                    "${getString(R.string.home_captive_label)}: ${formatTriStateBool(snapshot.captivePortalDetected)}",
                sizeSp = 12.5f,
                topMarginDp = 4,
                colorHex = COLOR_TEXT_SECONDARY
            )
        )
        scoreRow.addView(scoreInfoCol)
        healthCard.addView(scoreRow)

        val btnRow = horizontalRow(topMarginDp = 14)
        btnRow.addView(
            primaryButton(getString(R.string.home_diagnose_cta)) {
                switchTab(MainTab.DIAGNOSE)
                startDiagnosis(baseline = null)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f).apply {
                marginEnd = dp(8)
            }
        )
        btnRow.addView(
            secondaryButton(getString(R.string.home_refresh)) { renderCurrentTab() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f)
        )
        healthCard.addView(btnRow)
        contentContainer.addView(healthCard)

        // 2. AI Insight Gradient Card (matching .card.ai in HTML)
        val aiCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = FutureDrawables.aiGradient(this@MainActivity, 18)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val aiTop = horizontalRow(topMarginDp = 0)
        val aiBadge = TextView(this).apply {
            text = "✧"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            background = FutureDrawables.logoGradient(this@MainActivity, 12)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        }
        aiTop.addView(aiBadge)
        aiTop.addView(
            View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
        )
        aiTop.addView(pillLabel(getString(R.string.home_ai_insight_tag), "#2816BFFF", "#16BFFF"))
        aiCard.addView(aiTop)

        val aiHeadline = latestReport?.let {
            DeterministicFallbackExplainer.build(it, preferences.localeCode).headline
        } ?: getString(R.string.diag_title)
        val aiSummary = latestReport?.let {
            DeterministicFallbackExplainer.build(it, preferences.localeCode).plainLanguageSummary
        } ?: getString(R.string.diag_empty_state)

        aiCard.addView(bodyText(aiHeadline, sizeSp = 17f, bold = true, topMarginDp = 12, colorHex = "#EEF7FF"))
        aiCard.addView(bodyText(aiSummary, sizeSp = 12.5f, topMarginDp = 4, colorHex = "#C4D8EF"))
        aiCard.addView(
            primaryButton(getString(R.string.ai_open_assistant)) {
                switchTab(MainTab.ASSISTANT)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
        )
        contentContainer.addView(aiCard)

        // 3. 2x2 Quick Stat Grid (matching .grid.four -> 2x2 on mobile in HTML)
        val scores = latestReport?.componentScores
        val internetText = scores?.internetPerformance?.let { "$it / 100" } ?: formatTriStateBool(snapshot.internetValidated)
        val radioText = scores?.radioQuality?.let { "$it / 100" } ?: (snapshot.radioTechnology?.name ?: getString(R.string.home_unknown))
        val stabilityText = scores?.stability?.let { "$it / 100" } ?: "—"
        val netText = snapshot.transport.name

        val statRow1 = horizontalRow(topMarginDp = 0).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(10)
        }
        statRow1.addView(
            statTile("↓", getString(R.string.pro_score_internet), internetText),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        statRow1.addView(
            statTile("⌁", getString(R.string.pro_score_radio), radioText),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        contentContainer.addView(statRow1)

        val statRow2 = horizontalRow(topMarginDp = 0).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(12)
        }
        statRow2.addView(
            statTile("◷", getString(R.string.pro_score_stability), stabilityText),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        statRow2.addView(
            statTile("◉", getString(R.string.home_transport_label), netText),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        contentContainer.addView(statRow2)

        // 4. Foreground Live Monitor Card (strict 60s cap, auto-stops in onStop)
        contentContainer.addView(buildLiveMonitorCard())

        // 5. Onboarding / Permission Education Card (shown before OS prompt)
        val needsOptionalPerms = !capabilities.hasFineLocationPermission || !capabilities.hasReadPhoneStatePermission
        if (needsOptionalPerms && !preferences.permissionEducationDismissed) {
            val permCard = createCard(fillColor = COLOR_WARN_BG, strokeColor = COLOR_WARN_TEXT)
            permCard.addView(cardTitle(getString(R.string.perm_card_title), colorHex = COLOR_WARN_TEXT))
            permCard.addView(bodyText(getString(R.string.perm_card_body), sizeSp = 13f, topMarginDp = 6))

            val permActions = horizontalRow(topMarginDp = 12)
            permActions.addView(
                primaryButton(getString(R.string.perm_grant_cta)) {
                    requestOptionalRadioPermissions()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f).apply {
                    marginEnd = dp(8)
                }
            )
            permActions.addView(
                secondaryButton(getString(R.string.perm_not_now)) {
                    preferences.permissionEducationDismissed = true
                    renderCurrentTab()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f)
            )
            permCard.addView(permActions)
            contentContainer.addView(permCard)
        } else if (!needsOptionalPerms) {
            val okBanner = createCard(fillColor = COLOR_OK_BG, strokeColor = COLOR_OK_TEXT)
            okBanner.addView(bodyText(getString(R.string.perm_all_granted), colorHex = COLOR_OK_TEXT, bold = true))
            contentContainer.addView(okBanner)
        }

        // 6. Device Capability Availability Badges
        val capCard = createCard()
        capCard.addView(cardTitle(getString(R.string.home_capabilities_title)))
        capCard.addView(bodyText(getString(R.string.home_capabilities_note), sizeSp = 12f, topMarginDp = 2, colorHex = COLOR_TEXT_SECONDARY))
        capCard.addView(
            bodyText(
                "${capabilities.deviceFamily} • API ${capabilities.sdkInt} • ${capabilities.capabilityProfileVersion}",
                sizeSp = 12f,
                topMarginDp = 4,
                colorHex = palette.accent
            )
        )

        capabilities.items.forEach { item ->
            val itemBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = roundedRect(COLOR_SURFACE2, COLOR_BORDER, 12)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            val headerRow = horizontalRow(topMarginDp = 0)
            headerRow.addView(
                bodyText(item.capabilityCode, bold = true, sizeSp = 13f),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            headerRow.addView(availabilityBadge(item.availability))
            itemBox.addView(headerRow)
            itemBox.addView(bodyText(item.humanReadableReason, sizeSp = 12f, topMarginDp = 4, colorHex = COLOR_TEXT_SECONDARY))
            capCard.addView(itemBox)
        }
        contentContainer.addView(capCard)
    }

    private fun statTile(iconGlyph: String, label: String, value: String): View {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = FutureDrawables.cardGradient(this@MainActivity, palette, 16)
        }
        val ico = TextView(this).apply {
            text = iconGlyph
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(palette.accent))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            background = FutureDrawables.rounded(this@MainActivity, palette.accentSoft, null, 11)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
        }
        tile.addView(ico)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(bodyText(label, sizeSp = 11f, colorHex = COLOR_TEXT_SECONDARY))
        col.addView(bodyText(value, sizeSp = 15f, bold = true, topMarginDp = 2))
        tile.addView(col)
        return tile
    }

    private fun compactMetricCard(iconGlyph: String, label: String, value: String): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = FutureDrawables.cardGradient(this@MainActivity, palette, 14)
        }
        val top = horizontalRow(topMarginDp = 0)
        top.addView(
            bodyText(iconGlyph, sizeSp = 12f, bold = true, colorHex = palette.accent).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(4) }
            }
        )
        top.addView(bodyText(label, sizeSp = 10.5f, colorHex = COLOR_TEXT_SECONDARY))
        card.addView(top)
        card.addView(bodyText(value, sizeSp = 14f, bold = true, topMarginDp = 6))
        return card
    }

    // -------------------------------------------------------------------------
    // AI NETWORK ASSISTANT TAB (matching #assistant in Future Intelligence HTML)
    // -------------------------------------------------------------------------
    private fun renderAssistantTab() {
        val latest = activeRecord ?: cachedHistory.firstOrNull()
        val liveSnap = networkCollector.collectSnapshot(sessionId = "assistant-preview")
        if (assistantMessages.isEmpty()) {
            assistantMessages.add(LocalNetworkAssistant.initialGreeting(latest, liveSnap, preferences.localeCode))
        }

        // Top back + title row
        val navRow = horizontalRow(topMarginDp = 0).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(10)
        }
        navRow.addView(
            secondaryButton(getString(R.string.ai_back_home)) {
                switchTab(MainTab.HOME)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(10) }
            }
        )
        navRow.addView(
            bodyText(getString(R.string.ai_screen_title), sizeSp = 19f, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        contentContainer.addView(navRow)

        // Hero Gradient Banner (matching .hero in #assistant)
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = FutureDrawables.heroGradient(this@MainActivity, 20)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        hero.addView(
            pillLabel(getString(R.string.ai_screen_eyebrow), "#2816BFFF", "#16BFFF").apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
        )
        hero.addView(cardTitle(getString(R.string.ai_screen_title), colorHex = "#EEF7FF"))
        hero.addView(bodyText(getString(R.string.ai_screen_subtitle), sizeSp = 12.5f, topMarginDp = 4, colorHex = "#C4D8EF"))
        contentContainer.addView(hero)

        // Quick question chips
        val quickCard = createCard()
        val quickQuestions = listOf(
            getString(R.string.ai_quick_q1),
            getString(R.string.ai_quick_q2),
            getString(R.string.ai_quick_q3),
            getString(R.string.ai_quick_q4)
        )
        quickQuestions.forEachIndexed { idx, qText ->
            quickCard.addView(
                secondaryButton("$qText →") {
                    askAssistant(qText, latest, liveSnap)
                }.apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { if (idx > 0) topMargin = dp(8) }
                }
            )
        }
        contentContainer.addView(quickCard)

        // Conversation thread card
        val chatCard = createCard()
        assistantMessages.forEachIndexed { idx, msg ->
            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = if (msg.isUser) {
                    FutureDrawables.rounded(this@MainActivity, palette.accentSoft, palette.accent, 14)
                } else {
                    roundedRect(COLOR_SURFACE2, COLOR_BORDER, 14)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (idx > 0) topMargin = dp(8) }
            }
            val senderLabel = if (msg.isUser) getString(R.string.ai_you_label) else "✧ ${getString(R.string.app_name)}"
            bubble.addView(
                bodyText(
                    senderLabel,
                    sizeSp = 11.5f,
                    bold = true,
                    colorHex = if (msg.isUser) palette.accent else palette.violet
                )
            )
            bubble.addView(bodyText(msg.text, sizeSp = 13.5f, topMarginDp = 4))
            if (!msg.citations.isNullOrBlank()) {
                bubble.addView(
                    bodyText(msg.citations, sizeSp = 11f, topMarginDp = 6, colorHex = COLOR_TEXT_SECONDARY)
                )
            }
            chatCard.addView(bubble)
        }

        // Input row + Send button
        val inputRow = horizontalRow(topMarginDp = 12)
        val input = EditText(this).apply {
            hint = getString(R.string.ai_input_hint)
            setTextColor(Color.parseColor(COLOR_TEXT_PRIMARY))
            setHintTextColor(Color.parseColor(COLOR_TEXT_SECONDARY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedRect(COLOR_SURFACE2, COLOR_BORDER, 12)
            inputType = InputType.TYPE_CLASS_TEXT
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        inputRow.addView(input)
        inputRow.addView(
            primaryButton(getString(R.string.ai_send_cta)) {
                val query = input.text?.toString()?.trim().orEmpty()
                if (query.isNotEmpty()) {
                    input.setText("")
                    askAssistant(query, latest, liveSnap)
                }
            }
        )
        chatCard.addView(inputRow)
        chatCard.addView(
            bodyText(getString(R.string.ai_disclaimer), sizeSp = 11f, topMarginDp = 8, colorHex = COLOR_TEXT_SECONDARY)
        )
        contentContainer.addView(chatCard)
    }

    private fun askAssistant(question: String, record: StoredSessionRecord?, snapshot: ai.signalboost.contracts.NetworkSnapshot) {
        assistantMessages.add(AssistantMessage(isUser = true, text = question))
        assistantMessages.add(LocalNetworkAssistant.reply(question, record, snapshot, preferences.localeCode))
        renderCurrentTab()
    }

    // -------------------------------------------------------------------------
    // DIAGNOSE TAB
    // -------------------------------------------------------------------------
    private fun renderDiagnoseTab() {
        val headerRow = horizontalRow(topMarginDp = 0).apply {
            setPadding(0, 0, 0, dp(8))
        }
        headerRow.addView(
            sectionHeader(getString(R.string.diag_title), null),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val modeBtnLabel = if (preferences.uiMode == UiMode.SIMPLE) {
            getString(R.string.mode_switch_to_pro)
        } else {
            getString(R.string.mode_switch_to_simple)
        }
        headerRow.addView(
            secondaryButton(modeBtnLabel) {
                preferences.uiMode = if (preferences.uiMode == UiMode.SIMPLE) {
                    UiMode.PROFESSIONAL
                } else {
                    UiMode.SIMPLE
                }
                renderCurrentTab()
            }
        )
        contentContainer.addView(headerRow)

        // Pre-test data disclosure hero banner (FR-PERF-007, matching .hero in HTML)
        val disclosureCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = FutureDrawables.heroGradient(this@MainActivity, 20)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        disclosureCard.addView(
            pillLabel(
                "${networkCollector.currentTransport().name} • ${orchestrator.estimatedDataUsageLabel}",
                "#2816BFFF",
                "#16BFFF"
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
        )
        disclosureCard.addView(cardTitle(getString(R.string.diag_disclosure_title), colorHex = "#EEF7FF"))
        disclosureCard.addView(
            bodyText(
                getString(R.string.diag_disclosure_body),
                sizeSp = 13f,
                topMarginDp = 6,
                colorHex = "#C4D8EF"
            )
        )

        val actionRow = horizontalRow(topMarginDp = 14)
        val startBtn = primaryButton(getString(R.string.diag_start_cta)) {
            startDiagnosis(baseline = null)
        }.apply {
            isEnabled = !isDiagnosing
            alpha = if (isDiagnosing) 0.5f else 1f
        }
        val cancelBtn = dangerButton(getString(R.string.diag_cancel_cta)) {
            cancelActiveDiagnosis()
        }.apply {
            isEnabled = isDiagnosing
            alpha = if (isDiagnosing) 1f else 0.45f
        }
        actionRow.addView(
            startBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f).apply { marginEnd = dp(8) }
        )
        actionRow.addView(
            cancelBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f)
        )
        disclosureCard.addView(actionRow)
        contentContainer.addView(disclosureCard)

        // Live step status card with circular progress ring
        if (isDiagnosing) {
            val stepNum = when (currentStep) {
                ProbeStep.IDLE -> 0
                ProbeStep.COLLECTING_RADIO -> 1
                ProbeStep.MEASURING_DNS -> 2
                ProbeStep.MEASURING_LATENCY -> 3
                ProbeStep.MEASURING_THROUGHPUT -> 4
                ProbeStep.MEASURING_UPLOAD -> 5
                ProbeStep.EVALUATING_RULES -> 6
            }
            val progCard = createCard()
            val progRow = horizontalRow(topMarginDp = 0)
            val progRing = ScoreRingView(this).apply {
                progress = (stepNum / 6f).coerceIn(0.12f, 1f)
                ringColor = Color.parseColor(palette.accent)
                trackColor = Color.parseColor(palette.line)
                innerBgColor = Color.parseColor(palette.surface)
                primaryText = "$stepNum/6"
                secondaryText = "STEP"
                primaryTextColor = Color.parseColor(COLOR_TEXT_PRIMARY)
                secondaryTextColor = Color.parseColor(COLOR_TEXT_SECONDARY)
                layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply { marginEnd = dp(14) }
            }
            progRow.addView(progRing)
            val progCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            progCol.addView(cardTitle(getString(R.string.diag_running_label), colorHex = palette.accent))
            val stepTv = bodyText(stepLabel(currentStep), bold = true, topMarginDp = 4)
            progCol.addView(stepTv)
            progRow.addView(progCol)
            progCard.addView(progRow)
            contentContainer.addView(progCard)
            // NFR-ACC-001: re-rendered views emit no accessibility events on their own,
            // so announce the current step transition to screen readers explicitly.
            stepTv.announceForAccessibility(stepLabel(currentStep))
        } else if (lastCancelled) {
            val cancelCard = createCard(fillColor = COLOR_WARN_BG, strokeColor = COLOR_WARN_TEXT)
            cancelCard.addView(bodyText(getString(R.string.diag_cancelled_msg), colorHex = COLOR_WARN_TEXT, bold = true))
            contentContainer.addView(cancelCard)
        }

        val record = activeRecord
        if (record == null) {
            val emptyCard = createCard()
            emptyCard.addView(bodyText(getString(R.string.diag_empty_state), colorHex = COLOR_TEXT_SECONDARY))
            contentContainer.addView(emptyCard)
            return
        }

        val report = record.session.report
        if (report == null) {
            val emptyCard = createCard()
            emptyCard.addView(bodyText(getString(R.string.diag_empty_state), colorHex = COLOR_TEXT_SECONDARY))
            contentContainer.addView(emptyCard)
            return
        }

        val storedExp = record.explanation
        val isCloudValidated = storedExp != null &&
            !storedExp.fallbackUsed &&
            storedExp.validationStatus == AiValidationStatus.VALID
        val explanation = if (isCloudValidated) {
            storedExp!!
        } else {
            DeterministicFallbackExplainer.build(
                report = report,
                locale = preferences.localeCode,
                status = storedExp?.validationStatus ?: AiValidationStatus.FALLBACK_OFFLINE
            )
        }

        // Future Intelligence Result Score Ring summary card
        val avgScore = report.componentScores.let { sc ->
            listOfNotNull(sc.radioQuality, sc.internetPerformance, sc.stability, sc.dnsReachability)
                .takeIf { it.isNotEmpty() }
                ?.average()?.toInt()
        }
        val ringColorHex = when (report.overallStatus) {
            OverallStatus.GOOD -> palette.green
            OverallStatus.DEGRADED, OverallStatus.PARTIAL -> palette.yellow
            OverallStatus.POOR -> palette.red
            OverallStatus.INSUFFICIENT_EVIDENCE -> palette.accent
        }
        val scoreSummaryCard = createCard()
        val scoreTop = horizontalRow(topMarginDp = 0)
        val resultRing = ScoreRingView(this).apply {
            progress = avgScore?.let { (it / 100f).coerceIn(0.08f, 1f) } ?: 0.5f
            ringColor = Color.parseColor(ringColorHex)
            trackColor = Color.parseColor(palette.line)
            innerBgColor = Color.parseColor(palette.surface)
            primaryText = avgScore?.toString() ?: "—"
            secondaryText = if (avgScore != null) "/ 100" else report.overallStatus.name.take(6)
            primaryTextColor = Color.parseColor(COLOR_TEXT_PRIMARY)
            secondaryTextColor = Color.parseColor(COLOR_TEXT_SECONDARY)
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(96)).apply { marginEnd = dp(14) }
        }
        scoreTop.addView(resultRing)
        val scoreMeta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val badgeRow = horizontalRow(topMarginDp = 0)
        badgeRow.addView(statusBadge(report.overallStatus))
        scoreMeta.addView(badgeRow)
        scoreMeta.addView(bodyText(explanation.headline, sizeSp = 15f, bold = true, topMarginDp = 6))
        scoreMeta.addView(
            bodyText(
                "${getString(R.string.res_confidence_label)} ${report.confidence.name} • ${report.componentScores.dataCompleteness}%",
                sizeSp = 12f,
                topMarginDp = 4,
                colorHex = COLOR_TEXT_SECONDARY
            )
        )
        scoreTop.addView(scoreMeta)
        scoreSummaryCard.addView(scoreTop)
        contentContainer.addView(scoreSummaryCard)

        if (preferences.uiMode == UiMode.SIMPLE) {
            renderSimpleResultView(record, report, explanation, isCloudValidated)
        } else {
            renderProfessionalResultView(record, report, explanation, isCloudValidated)
        }
    }

    private fun renderSimpleResultView(
        record: StoredSessionRecord,
        report: DiagnosticReport,
        explanation: AiExplanation,
        isCloudValidated: Boolean
    ) {
        val snapshot = record.session.snapshots.lastOrNull()
        val perf = record.session.measurements.lastOrNull()

        // Tier 1: Plain-language status
        val tier1 = createCard()
        tier1.addView(tierLabel(getString(R.string.res_tier_status)))
        val statusRow = horizontalRow(topMarginDp = 6)
        statusRow.addView(statusBadge(report.overallStatus))
        val sourceLabel = if (isCloudValidated) {
            getString(R.string.res_source_cloud_ai)
        } else {
            getString(R.string.res_source_offline_det)
        }
        statusRow.addView(
            bodyText(
                "  ${getString(R.string.mode_simple)} • $sourceLabel",
                sizeSp = 12f,
                colorHex = COLOR_TEXT_SECONDARY
            )
        )
        tier1.addView(statusRow)
        tier1.addView(bodyText(explanation.headline, sizeSp = 18f, bold = true, topMarginDp = 8))
        contentContainer.addView(tier1)

        // Tier 2: What was measured
        val tier2 = createCard()
        tier2.addView(tierLabel(getString(R.string.res_tier_measured)))
        tier2.addView(keyValueRow(getString(R.string.home_transport_label), record.session.transport.name))
        val radioMetric = snapshot?.metrics?.firstOrNull {
            it.code in setOf("LTE_RSRP", "NR_SS_RSRP", "WIFI_RSSI")
        }
        if (radioMetric != null) {
            val radioText = if (radioMetric.numericValue != null) {
                "${radioMetric.numericValue!!.toInt()} ${radioMetric.unit.orEmpty()} (${radioMetric.code})"
            } else {
                "${radioMetric.availability.name} (${radioMetric.code})"
            }
            tier2.addView(keyValueRow("Signal", radioText))
        }
        val dlText = perf?.downloadBps?.let { String.format(Locale.US, "%.2f Mbps", it / 1_000_000.0) }
            ?: getString(R.string.res_na)
        val ulText = perf?.uploadBps?.let { String.format(Locale.US, "%.2f Mbps", it / 1_000_000.0) }
            ?: getString(R.string.res_na)
        val latText = perf?.latencyMs?.let { String.format(Locale.US, "%.0f ms", it) }
            ?: getString(R.string.res_na)
        val dnsText = perf?.dnsDurationMs?.let { String.format(Locale.US, "%.0f ms", it) }
            ?: getString(R.string.res_na)
        tier2.addView(keyValueRow("Download", dlText))
        tier2.addView(keyValueRow("Upload", ulText))
        tier2.addView(keyValueRow("Latency (RTT)", latText))
        tier2.addView(keyValueRow("DNS", dnsText))
        contentContainer.addView(tier2)

        // Personal Local Baseline comparison card (MVP P1 / D4)
        contentContainer.addView(buildPersonalBaselineCard(record))
        buildMultiEndpointComparisonCard(record)?.let { contentContainer.addView(it) }

        // Tier 3: What the evidence suggests (top 3 findings)
        val tier3 = createCard()
        tier3.addView(tierLabel(getString(R.string.res_tier_evidence)))
        tier3.addView(bodyText(explanation.plainLanguageSummary, topMarginDp = 6))
        if (report.findings.isEmpty()) {
            tier3.addView(bodyText(getString(R.string.res_no_degradation), sizeSp = 13f, topMarginDp = 6, colorHex = COLOR_OK_TEXT))
        } else {
            report.findings.take(3).forEach { f ->
                tier3.addView(
                    bodyText(
                        "• ${f.category.name} [${f.severity.name} / ${f.confidence.name}] (refs: ${f.evidenceRefs.size})",
                        sizeSp = 13f,
                        bold = true,
                        topMarginDp = 6
                    )
                )
            }
        }
        contentContainer.addView(tier3)

        // Tier 4: Confidence and why
        val tier4 = createCard()
        tier4.addView(tierLabel(getString(R.string.res_tier_confidence)))
        tier4.addView(
            keyValueRow(
                getString(R.string.res_confidence_label),
                report.confidence.name
            )
        )
        tier4.addView(
            keyValueRow(
                getString(R.string.res_completeness_label),
                "${report.componentScores.dataCompleteness}%"
            )
        )
        explanation.alternativeExplanations.forEach { alt ->
            tier4.addView(bodyText("• $alt", sizeSp = 12f, topMarginDp = 4, colorHex = COLOR_TEXT_SECONDARY))
        }
        contentContainer.addView(tier4)

        // Tier 5: What cannot be known
        val tier5 = createCard()
        tier5.addView(tierLabel(getString(R.string.res_tier_unknowns)))
        explanation.unknowns.forEach { u ->
            tier5.addView(bodyText("• $u", sizeSp = 13f, topMarginDp = 4))
        }
        contentContainer.addView(tier5)

        // Tier 6: Primary recommended actions
        val tier6 = createCard()
        tier6.addView(tierLabel(getString(R.string.res_tier_actions)))
        explanation.recommendedActions.forEachIndexed { idx, action ->
            tier6.addView(bodyText("${idx + 1}. ${action.title}", bold = true, topMarginDp = 8))
            action.steps.forEach { step ->
                tier6.addView(bodyText("   – $step", sizeSp = 13f, topMarginDp = 2))
            }
            tier6.addView(
                bodyText(
                    "   ${getString(R.string.res_expected_outcome)} ${action.expectedOutcome}",
                    sizeSp = 12f,
                    topMarginDp = 2,
                    colorHex = COLOR_TEXT_SECONDARY
                )
            )
        }
        contentContainer.addView(tier6)

        // Tier 7: Retest & Compare CTA + Secondary Endpoint Retest + Comparison card
        val tier7 = createCard()
        tier7.addView(tierLabel(getString(R.string.res_tier_retest)))
        val primaryActionCode = explanation.recommendedActions.firstOrNull()?.actionCode
        tier7.addView(
            primaryButton(getString(R.string.res_retest_same_cta)) {
                startDiagnosis(
                    baseline = record.session,
                    actionTaken = primaryActionCode ?: ActionCode.RETEST_SAME_NETWORK,
                    excludeEndpointId = null
                )
            }.apply {
                isEnabled = !isDiagnosing
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
        )
        tier7.addView(
            secondaryButton(getString(R.string.res_retest_second_endpoint_cta)) {
                startDiagnosis(
                    baseline = record.session,
                    actionTaken = ActionCode.RETEST_SECOND_ENDPOINT,
                    excludeEndpointId = perf?.endpointId
                )
            }.apply {
                isEnabled = !isDiagnosing
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
        )
        record.comparison?.let { cmp ->
            tier7.addView(buildComparisonBox(cmp))
        }
        contentContainer.addView(tier7)

        // Tier 8: Expandable technical detail
        val tier8 = createCard()
        tier8.addView(tierLabel(getString(R.string.res_tier_tech)))
        tier8.addView(
            secondaryButton(
                if (techDetailsExpanded) getString(R.string.res_hide_tech) else getString(R.string.res_show_tech)
            ) {
                techDetailsExpanded = !techDetailsExpanded
                renderCurrentTab()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
        )
        if (techDetailsExpanded) {
            tier8.addView(
                bodyText(
                    "sessionId=${record.session.sessionId}\nruleset=${report.rulesetVersion} | scoring=${report.scoringVersion} | fallback=${explanation.modelId}",
                    sizeSp = 12f,
                    topMarginDp = 8,
                    colorHex = COLOR_TEXT_SECONDARY
                )
            )
            tier8.addView(buildComponentScoresSummary(report))
            snapshot?.metrics?.forEach { m ->
                tier8.addView(bodyText(formatMetricOneLine(m), sizeSp = 12f, topMarginDp = 4))
            }
        }
        contentContainer.addView(tier8)
    }

    private fun renderProfessionalResultView(
        record: StoredSessionRecord,
        report: DiagnosticReport,
        explanation: AiExplanation,
        isCloudValidated: Boolean
    ) {
        val snapshot = record.session.snapshots.lastOrNull()
        val perf = record.session.measurements.lastOrNull()

        // Metadata & JSON Export Card
        val metaCard = createCard()
        metaCard.addView(cardTitle(getString(R.string.pro_meta_title)))
        metaCard.addView(statusBadge(report.overallStatus))
        metaCard.addView(keyValueRow("Session ID", record.session.sessionId))
        metaCard.addView(keyValueRow("Timestamp", record.session.startedAtIso))
        metaCard.addView(keyValueRow("Transport / RAT", "${record.session.transport} / ${record.session.radioTechnology ?: "N/A"}"))
        metaCard.addView(keyValueRow("Ruleset / Scoring", "${report.rulesetVersion} / ${report.scoringVersion}"))
        metaCard.addView(keyValueRow("Diagnosis / Capability", "${report.diagnosisVersion} / ${record.session.capabilityProfileVersion}"))
        metaCard.addView(keyValueRow("Confidence", report.confidence.name))
        metaCard.addView(
            keyValueRow(
                "Explanation",
                if (isCloudValidated) {
                    "${getString(R.string.res_source_cloud_ai)} (${explanation.modelId ?: "cloud"})"
                } else {
                    "${getString(R.string.res_source_offline_det)} (${explanation.validationStatus.name})"
                }
            )
        )
        metaCard.addView(bodyText(explanation.headline, bold = true, topMarginDp = 8))

        val proBtnRow = horizontalRow(topMarginDp = 10)
        proBtnRow.addView(
            primaryButton(getString(R.string.pro_copy_json)) {
                copySessionJson(record)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        )
        proBtnRow.addView(
            secondaryButton(getString(R.string.res_retest_same_cta)) {
                startDiagnosis(
                    baseline = record.session,
                    actionTaken = explanation.recommendedActions.firstOrNull()?.actionCode ?: ActionCode.RETEST_SAME_NETWORK,
                    excludeEndpointId = null
                )
            }.apply { isEnabled = !isDiagnosing },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        metaCard.addView(proBtnRow)
        metaCard.addView(
            secondaryButton(getString(R.string.res_retest_second_endpoint_cta)) {
                startDiagnosis(
                    baseline = record.session,
                    actionTaken = ActionCode.RETEST_SECOND_ENDPOINT,
                    excludeEndpointId = perf?.endpointId
                )
            }.apply {
                isEnabled = !isDiagnosing
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
        )
        record.comparison?.let { cmp ->
            metaCard.addView(buildComparisonBox(cmp))
        }
        contentContainer.addView(metaCard)

        // Separate Component Scores Card (null -> N/A, never 0!)
        val scoresCard = createCard()
        scoresCard.addView(cardTitle(getString(R.string.pro_scores_title)))
        scoresCard.addView(buildComponentScoresSummary(report))
        contentContainer.addView(scoresCard)

        // Personal Local Baseline comparison card (MVP P1 / D4)
        contentContainer.addView(buildPersonalBaselineCard(record))
        buildMultiEndpointComparisonCard(record)?.let { contentContainer.addView(it) }

        // Raw MetricValue Table
        val metricsCard = createCard()
        metricsCard.addView(cardTitle(getString(R.string.pro_metrics_title)))
        if (snapshot == null || snapshot.metrics.isEmpty()) {
            metricsCard.addView(bodyText(getString(R.string.res_na), topMarginDp = 6))
        } else {
            snapshot.metrics.forEach { m ->
                metricsCard.addView(buildProMetricRow(m))
            }
        }
        contentContainer.addView(metricsCard)

        // Performance Measurement Details
        val perfCard = createCard()
        perfCard.addView(cardTitle(getString(R.string.pro_perf_title)))
        if (perf == null) {
            perfCard.addView(bodyText(getString(R.string.res_na), topMarginDp = 6))
        } else {
            perfCard.addView(keyValueRow("Measurement ID", perf.measurementId))
            perfCard.addView(keyValueRow("Endpoint / Region", "${perf.endpointId} (${perf.endpointRegion})"))
            perfCard.addView(keyValueRow("Method Version", "${perf.testMethodVersion} (${perf.protocol})"))
            perfCard.addView(keyValueRow("Status", perf.status.name))
            perfCard.addView(
                keyValueRow(
                    "Download Goodput",
                    perf.downloadBps?.let { String.format(Locale.US, "%.2f Mbps (%d bps)", it / 1_000_000.0, it) }
                        ?: getString(R.string.res_na)
                )
            )
            perfCard.addView(
                keyValueRow(
                    "Upload Goodput",
                    perf.uploadBps?.let { String.format(Locale.US, "%.2f Mbps (%d bps)", it / 1_000_000.0, it) }
                        ?: getString(R.string.res_na)
                )
            )
            perfCard.addView(
                keyValueRow(
                    "Latency (RTT)",
                    perf.latencyMs?.let { String.format(Locale.US, "%.1f ms (n=%d)", it, perf.latencySampleCount) }
                        ?: getString(R.string.res_na)
                )
            )
            perfCard.addView(
                keyValueRow(
                    "Jitter",
                    perf.jitterMs?.let { String.format(Locale.US, "%.1f ms [%s]", it, perf.jitterMethod.orEmpty()) }
                        ?: getString(R.string.res_na)
                )
            )
            perfCard.addView(
                keyValueRow(
                    "Packet Loss",
                    perf.packetLossRatio?.let { String.format(Locale.US, "%.1f%% [%s]", it * 100.0, perf.packetLossMethod.orEmpty()) }
                        ?: getString(R.string.res_na)
                )
            )
            perfCard.addView(
                keyValueRow(
                    "DNS Lookup",
                    perf.dnsDurationMs?.let { String.format(Locale.US, "%.1f ms (%s)", it, perf.dnsResolverPath.orEmpty()) }
                        ?: getString(R.string.res_na)
                )
            )
            perfCard.addView(keyValueRow("Bytes Downloaded", "${perf.bytesDownloaded} B"))
            perfCard.addView(keyValueRow("Bytes Uploaded", "${perf.bytesUploaded} B"))
            perfCard.addView(keyValueRow("Quality Flags", perf.qualityFlags.joinToString(", ").ifEmpty { "NONE" }))
        }
        contentContainer.addView(perfCard)

        // Deterministic Findings & Unknowns
        val findingsCard = createCard()
        findingsCard.addView(cardTitle(getString(R.string.pro_findings_title)))
        if (report.findings.isEmpty()) {
            findingsCard.addView(bodyText(getString(R.string.res_no_degradation), topMarginDp = 6, colorHex = COLOR_OK_TEXT))
        } else {
            report.findings.forEach { f ->
                val fBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = roundedRect(COLOR_SURFACE2, COLOR_BORDER, 12)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }
                fBox.addView(bodyText("${f.ruleId} (${f.ruleVersion}) — ${f.category.name}", bold = true, sizeSp = 13f))
                fBox.addView(bodyText("Severity: ${f.severity} | Confidence: ${f.confidence}", sizeSp = 12f, topMarginDp = 2))
                fBox.addView(bodyText("evidenceRefs: ${f.evidenceRefs.joinToString(", ")}", sizeSp = 12f, topMarginDp = 2, colorHex = COLOR_TEXT_SECONDARY))
                f.limitations.forEach { lim ->
                    fBox.addView(bodyText("Limit: $lim", sizeSp = 12f, topMarginDp = 2, colorHex = COLOR_TEXT_SECONDARY))
                }
                findingsCard.addView(fBox)
            }
        }
        report.unknowns.forEach { u ->
            findingsCard.addView(bodyText("Unknown: $u", sizeSp = 12f, topMarginDp = 6, colorHex = COLOR_TEXT_SECONDARY))
        }
        contentContainer.addView(findingsCard)
    }

    // -------------------------------------------------------------------------
    // HISTORY TAB
    // -------------------------------------------------------------------------
    private fun renderHistoryTab() {
        val headerRow = horizontalRow(topMarginDp = 0)
        headerRow.addView(
            sectionHeader(
                "${getString(R.string.history_title)} (${cachedHistory.size})",
                getString(R.string.history_subtitle)
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (cachedHistory.isNotEmpty()) {
            headerRow.addView(
                dangerButton(getString(R.string.history_delete_all)) {
                    confirmDeleteAllHistory()
                }
            )
        }
        contentContainer.addView(headerRow)

        if (cachedHistory.isEmpty()) {
            val emptyCard = createCard()
            emptyCard.addView(bodyText(getString(R.string.history_empty), colorHex = COLOR_TEXT_SECONDARY))
            contentContainer.addView(emptyCard)
            return
        }

        // Analytics summary row (matching .grid.three in #history of HTML)
        val dlValues = cachedHistory.mapNotNull { it.session.measurements.lastOrNull()?.downloadBps }
        val rttValues = cachedHistory.mapNotNull { it.session.measurements.lastOrNull()?.latencyMs }
        val avgDl = dlValues.takeIf { it.isNotEmpty() }?.average()?.let {
            String.format(Locale.US, "%.1f Mbps", it / 1_000_000.0)
        } ?: "—"
        val avgRtt = rttValues.takeIf { it.isNotEmpty() }?.average()?.let {
            String.format(Locale.US, "%.0f ms", it)
        } ?: "—"

        val summaryRow = horizontalRow(topMarginDp = 4).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(12)
        }
        summaryRow.addView(
            compactMetricCard("↓", "Avg DL", avgDl),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        )
        summaryRow.addView(
            compactMetricCard("◷", "Avg Ping", avgRtt),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        )
        summaryRow.addView(
            compactMetricCard("▥", "Sessions", cachedHistory.size.toString()),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        contentContainer.addView(summaryRow)

        // Performance trend chart card (matching .chart in #history of HTML)
        val trendScores = cachedHistory.reversed().mapNotNull { rec ->
            val sc = rec.session.report?.componentScores ?: return@mapNotNull null
            listOfNotNull(sc.radioQuality, sc.internetPerformance, sc.stability, sc.dnsReachability)
                .takeIf { it.isNotEmpty() }
                ?.average()?.let { (it / 100.0).toFloat().coerceIn(0.08f, 0.96f) }
        }
        if (trendScores.isNotEmpty()) {
            val trendCard = createCard()
            val trendTop = horizontalRow(topMarginDp = 0)
            trendTop.addView(
                cardTitle(getString(R.string.history_title)),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            trendTop.addView(pillLabel("${cachedHistory.size}x", palette.accentSoft, palette.accent))
            trendCard.addView(trendTop)
            val chart = SignalChartView(this).apply {
                lineColor = Color.parseColor(palette.accent)
                gridColor = Color.parseColor(palette.line)
                points = if (trendScores.size == 1) listOf(trendScores[0], trendScores[0]) else trendScores
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(110)
                ).apply { topMargin = dp(10) }
            }
            trendCard.addView(chart)
            contentContainer.addView(trendCard)
        }

        cachedHistory.forEach { record ->
            val card = createCard()
            val report = record.session.report
            val localizedHeadline = if (report != null) {
                DeterministicFallbackExplainer.build(report, preferences.localeCode).headline
            } else {
                record.explanation?.headline ?: record.session.sessionId
            }

            val topRow = horizontalRow(topMarginDp = 0)
            topRow.addView(
                bodyText(record.session.startedAtIso.take(19).replace('T', ' '), sizeSp = 12f, colorHex = COLOR_TEXT_SECONDARY),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (report != null) {
                topRow.addView(statusBadge(report.overallStatus))
            }
            card.addView(topRow)

            card.addView(bodyText(localizedHeadline, bold = true, sizeSp = 15f, topMarginDp = 6))
            card.addView(
                bodyText(
                    "${record.session.transport} • ${record.session.radioTechnology ?: "N/A"} • ${getString(R.string.res_confidence_label)} ${report?.confidence?.name ?: "N/A"}",
                    sizeSp = 12f,
                    topMarginDp = 4,
                    colorHex = COLOR_TEXT_SECONDARY
                )
            )

            val actionsRow = horizontalRow(topMarginDp = 10)
            actionsRow.addView(
                primaryButton(getString(R.string.history_open)) {
                    activeRecord = record
                    lastCancelled = false
                    switchTab(MainTab.DIAGNOSE)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply { marginEnd = dp(6) }
            )
            actionsRow.addView(
                dangerButton(getString(R.string.history_delete_one)) {
                    confirmDeleteSingleSession(record.session.sessionId)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f)
            )
            card.addView(actionsRow)
            card.setOnClickListener {
                activeRecord = record
                lastCancelled = false
                switchTab(MainTab.DIAGNOSE)
            }
            contentContainer.addView(card)
        }
    }

    // -------------------------------------------------------------------------
    // SETTINGS TAB
    // -------------------------------------------------------------------------
    private fun renderSettingsTab() {
        contentContainer.addView(sectionHeader(getString(R.string.settings_title), null))

        // 0. Appearance (Future Intelligence Dark / Light theme)
        val themeCard = createCard()
        themeCard.addView(cardTitle(getString(R.string.settings_theme_section)))
        themeCard.addView(bodyText(getString(R.string.settings_theme_desc), sizeSp = 12f, topMarginDp = 4, colorHex = COLOR_TEXT_SECONDARY))
        val themeRow = horizontalRow(topMarginDp = 10)
        val isDark = preferences.darkThemeEnabled
        themeRow.addView(
            selectablePillButton(getString(R.string.settings_theme_dark), selected = isDark) {
                if (!preferences.darkThemeEnabled) {
                    preferences.darkThemeEnabled = true
                    recreate()
                }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        themeRow.addView(
            selectablePillButton(getString(R.string.settings_theme_light), selected = !isDark) {
                if (preferences.darkThemeEnabled) {
                    preferences.darkThemeEnabled = false
                    recreate()
                }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        themeCard.addView(themeRow)
        contentContainer.addView(themeCard)

        // 1. Simple vs Professional Mode
        val modeCard = createCard()
        modeCard.addView(cardTitle(getString(R.string.settings_mode_section)))
        modeCard.addView(bodyText(getString(R.string.settings_mode_desc), sizeSp = 12f, topMarginDp = 4, colorHex = COLOR_TEXT_SECONDARY))
        val modeRow = horizontalRow(topMarginDp = 10)
        val isSimple = preferences.uiMode == UiMode.SIMPLE
        modeRow.addView(
            selectablePillButton(getString(R.string.mode_simple), selected = isSimple) {
                preferences.uiMode = UiMode.SIMPLE
                renderCurrentTab()
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        )
        modeRow.addView(
            selectablePillButton(getString(R.string.mode_professional), selected = !isSimple) {
                preferences.uiMode = UiMode.PROFESSIONAL
                renderCurrentTab()
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        modeCard.addView(modeRow)
        contentContainer.addView(modeCard)

        // 2. Language Selector (EN / UZ / RU)
        val langCard = createCard()
        langCard.addView(cardTitle(getString(R.string.settings_lang_section)))
        val langRow = horizontalRow(topMarginDp = 8)
        val currentLocale = preferences.localeCode
        listOf(
            LocaleCode.EN to R.string.settings_lang_en,
            LocaleCode.UZ to R.string.settings_lang_uz,
            LocaleCode.RU to R.string.settings_lang_ru
        ).forEachIndexed { idx, (code, labelRes) ->
            langRow.addView(
                selectablePillButton(getString(labelRes), selected = currentLocale == code) {
                    if (preferences.localeCode != code) {
                        preferences.localeCode = code
                        recreate()
                    }
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 2) marginEnd = dp(6)
                }
            )
        }
        langCard.addView(langRow)
        contentContainer.addView(langCard)

        // 3. Granular Privacy Consents (Crowd Telemetry strictly opt-in, default OFF)
        val consentCard = createCard()
        consentCard.addView(cardTitle(getString(R.string.settings_consent_section)))
        consentCard.addView(bodyText(getString(R.string.settings_consent_desc), sizeSp = 12f, topMarginDp = 4))

        preferences.getAllConsents().forEach { record ->
            consentCard.addView(buildConsentItemView(record))
        }

        consentCard.addView(
            dangerButton(getString(R.string.settings_withdraw_all)) {
                preferences.withdrawAllOptional()
                renderCurrentTab()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
        )
        contentContainer.addView(consentCard)

        // 3b. Optional Backend URL & Cloud AI Explanation toggle
        contentContainer.addView(buildCloudBackendSettingsCard())

        // 4. Optional Permissions Review
        val permCard = createCard()
        permCard.addView(cardTitle(getString(R.string.settings_permissions_section)))
        val hasPhone = networkCollector.hasReadPhoneStatePermission()
        val hasLoc = networkCollector.hasFineLocationPermission()
        permCard.addView(keyValueRow("READ_PHONE_STATE", if (hasPhone) "GRANTED" else "NOT_GRANTED"))
        permCard.addView(keyValueRow("ACCESS_FINE_LOCATION", if (hasLoc) "GRANTED" else "NOT_GRANTED"))
        permCard.addView(
            secondaryButton(getString(R.string.settings_permissions_btn)) {
                preferences.permissionEducationDismissed = false
                requestOptionalRadioPermissions()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
        )
        contentContainer.addView(permCard)

        // 5. Local Crash Reports (EPIC-01; local-only, user-deletable, never uploaded)
        val crashStore = (application as SignalBoostApplication).crashReportStore
        val crashCard = createCard()
        crashCard.addView(cardTitle(getString(R.string.settings_crash_section)))
        crashCard.addView(bodyText(getString(R.string.settings_crash_desc), sizeSp = 12f, topMarginDp = 4))
        crashCard.addView(
            bodyText(
                getString(R.string.settings_crash_count_fmt, crashStore.count()),
                bold = true,
                sizeSp = 13f,
                topMarginDp = 8
            )
        )
        crashCard.addView(
            dangerButton(getString(R.string.settings_crash_clear)) {
                crashStore.clear()
                renderCurrentTab()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
        )
        contentContainer.addView(crashCard)
    }

    private fun buildConsentItemView(record: ConsentRecord): View {
        val (titleRes, descRes) = when (record.purpose) {
            ConsentPurpose.LOCAL_DIAGNOSTICS -> R.string.consent_local_title to R.string.consent_local_desc
            ConsentPurpose.CLOUD_HISTORY_SYNC -> R.string.consent_cloud_title to R.string.consent_cloud_desc
            ConsentPurpose.AI_EXTERNAL_EXPLANATION -> R.string.consent_ai_title to R.string.consent_ai_desc
            ConsentPurpose.CROWD_TELEMETRY -> R.string.consent_crowd_title to R.string.consent_crowd_desc
            ConsentPurpose.OPTIONAL_ANALYTICS -> R.string.consent_analytics_title to R.string.consent_analytics_desc
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = roundedRect(COLOR_SURFACE2, COLOR_BORDER, 12)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val row = horizontalRow(topMarginDp = 0)
        row.addView(
            bodyText(getString(titleRes), bold = true, sizeSp = 14f),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val toggle = SwitchCompat(this).apply {
            isChecked = record.granted
            contentDescription = getString(titleRes)
            setOnCheckedChangeListener { _, isChecked ->
                preferences.updateConsent(record.purpose, isChecked)
                renderCurrentTab()
            }
        }
        row.addView(toggle)
        box.addView(row)

        box.addView(bodyText(getString(descRes), sizeSp = 12f, topMarginDp = 4))
        val meta = buildString {
            append("${getString(R.string.consent_meta_policy)} ${record.policyVersion}")
            append(" • ${getString(R.string.consent_meta_recorded)} ${record.recordedAtIso.take(19)}")
            if (record.withdrawnAtIso != null) {
                append("\n${getString(R.string.consent_meta_withdrawn)} ${record.withdrawnAtIso!!.take(19)}")
            }
        }
        box.addView(bodyText(meta, sizeSp = 11f, topMarginDp = 4, colorHex = COLOR_TEXT_SECONDARY))
        return box
    }

    // -------------------------------------------------------------------------
    // ACTIONS & COROUTINE EXECUTION
    // -------------------------------------------------------------------------
    private fun startDiagnosis(
        baseline: ai.signalboost.domain.DiagnosticSession?,
        actionTaken: ActionCode? = null,
        excludeEndpointId: String? = null
    ) {
        if (isDiagnosing) return
        isDiagnosing = true
        lastCancelled = false
        currentStep = ProbeStep.COLLECTING_RADIO
        renderCurrentTab()

        activeJob = activityScope.launch {
            try {
                val record = orchestrator.runDiagnosis(
                    locale = preferences.localeCode,
                    uiMode = preferences.uiMode,
                    baselineSession = baseline,
                    actionTaken = actionTaken,
                    excludeEndpointId = excludeEndpointId,
                    onStep = { step ->
                        runOnUiThread {
                            currentStep = step
                            if (currentTab == MainTab.DIAGNOSE) renderCurrentTab()
                        }
                    }
                )
                val history = historyRepository.list(limit = 50)
                runOnUiThread {
                    isDiagnosing = false
                    currentStep = ProbeStep.IDLE
                    activeRecord = record
                    cachedHistory = history
                    renderCurrentTab()
                    // NFR-ACC-001: notify screen-reader users that results are ready.
                    contentContainer.announceForAccessibility(getString(R.string.diag_complete_a11y))
                }
            } catch (_: CancellationException) {
                runOnUiThread {
                    isDiagnosing = false
                    currentStep = ProbeStep.IDLE
                    lastCancelled = true
                    renderCurrentTab()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    isDiagnosing = false
                    currentStep = ProbeStep.IDLE
                    Toast.makeText(
                        this@MainActivity,
                        "Diagnostic error: ${t.javaClass.simpleName}",
                        Toast.LENGTH_SHORT
                    ).show()
                    renderCurrentTab()
                }
            }
        }
    }

    private fun cancelActiveDiagnosis() {
        activeJob?.cancel()
        activeJob = null
        isDiagnosing = false
        currentStep = ProbeStep.IDLE
        lastCancelled = true
        renderCurrentTab()
    }

    private fun loadHistoryAsync(renderOnDone: Boolean = false) {
        activityScope.launch {
            val list = historyRepository.list(limit = 50)
            runOnUiThread {
                cachedHistory = list
                if (activeRecord == null && list.isNotEmpty()) {
                    activeRecord = list.first()
                }
                if (renderOnDone || currentTab == MainTab.HISTORY) {
                    renderCurrentTab()
                }
            }
        }
    }

    private fun confirmDeleteSingleSession(sessionId: String) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.history_confirm_delete_one_title))
            .setMessage(getString(R.string.history_confirm_delete_one_msg))
            .setPositiveButton(getString(R.string.dialog_confirm)) { _, _ ->
                activityScope.launch {
                    historyRepository.deleteById(sessionId)
                    val updated = historyRepository.list(limit = 50)
                    runOnUiThread {
                        if (activeRecord?.session?.sessionId == sessionId) {
                            activeRecord = updated.firstOrNull()
                        }
                        cachedHistory = updated
                        renderCurrentTab()
                    }
                }
            }
            .setNegativeButton(getString(R.string.dialog_cancel), null)
            .show()
    }

    private fun confirmDeleteAllHistory() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.history_confirm_delete_all_title))
            .setMessage(getString(R.string.history_confirm_delete_all_msg))
            .setPositiveButton(getString(R.string.dialog_confirm)) { _, _ ->
                activityScope.launch {
                    historyRepository.deleteAll()
                    runOnUiThread {
                        cachedHistory = emptyList()
                        activeRecord = null
                        renderCurrentTab()
                    }
                }
            }
            .setNegativeButton(getString(R.string.dialog_cancel), null)
            .show()
    }

    private fun requestOptionalRadioPermissions() {
        val permsToRequest = buildList {
            if (!networkCollector.hasReadPhoneStatePermission()) add(Manifest.permission.READ_PHONE_STATE)
            if (!networkCollector.hasFineLocationPermission()) add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (permsToRequest.isNotEmpty()) {
            ActivityCompat.requestPermissions(
                this,
                permsToRequest.toTypedArray(),
                REQ_OPTIONAL_RADIO_PERMS
            )
        } else {
            renderCurrentTab()
        }
    }

    private fun copySessionJson(record: StoredSessionRecord) {
        val rawJson = prettyJson.encodeToString(record)
        val safeJson = PiiRedactor.redact(rawJson)
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("SignalBoost Session", safeJson))
        Toast.makeText(this, getString(R.string.pro_json_copied), Toast.LENGTH_SHORT).show()
    }

    // -------------------------------------------------------------------------
    // UI COMPONENT HELPERS
    // -------------------------------------------------------------------------
    private fun buildComponentScoresSummary(report: DiagnosticReport): View {
        val scores = report.componentScores
        val na = getString(R.string.res_na)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        // Strictly render null component scores as N/A (never 0)
        box.addView(keyValueRow(getString(R.string.pro_score_radio), scores.radioQuality?.let { "$it / 100" } ?: na))
        box.addView(keyValueRow(getString(R.string.pro_score_internet), scores.internetPerformance?.let { "$it / 100" } ?: na))
        box.addView(keyValueRow(getString(R.string.pro_score_stability), scores.stability?.let { "$it / 100" } ?: na))
        box.addView(keyValueRow(getString(R.string.pro_score_dns), scores.dnsReachability?.let { "$it / 100" } ?: na))
        box.addView(keyValueRow(getString(R.string.pro_score_completeness), "${scores.dataCompleteness}%"))
        return box
    }

    private fun buildComparisonBox(cmp: RetestComparison): View {
        val bgHex = when (cmp.outcome) {
            ComparisonOutcome.IMPROVED -> COLOR_OK_BG
            ComparisonOutcome.DEGRADED -> COLOR_BAD_BG
            else -> COLOR_INFO_BG
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = roundedRect(bgHex, COLOR_BORDER, 8)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val na = getString(R.string.res_na)
        box.addView(cardTitle(getString(R.string.cmp_title)))
        box.addView(keyValueRow(getString(R.string.cmp_outcome_label), cmp.outcome.name))
        box.addView(keyValueRow(getString(R.string.cmp_comparability_label), cmp.methodComparability.name))
        box.addView(
            keyValueRow(
                getString(R.string.cmp_download_delta),
                cmp.downloadDeltaPct?.let { String.format(Locale.US, "%+.1f%%", it) } ?: na
            )
        )
        box.addView(
            keyValueRow(
                getString(R.string.cmp_latency_delta),
                cmp.latencyDeltaMs?.let { String.format(Locale.US, "%+.1f ms", it) } ?: na
            )
        )
        box.addView(
            keyValueRow(
                getString(R.string.cmp_signal_delta),
                cmp.rsrpDeltaDbm?.let { String.format(Locale.US, "%+.1f dBm", it) } ?: na
            )
        )
        if (cmp.differences.isNotEmpty()) {
            box.addView(bodyText(getString(R.string.cmp_differences_label), bold = true, sizeSp = 12f, topMarginDp = 6))
            cmp.differences.forEach { diff ->
                box.addView(bodyText("• $diff", sizeSp = 12f, topMarginDp = 2))
            }
        }
        return box
    }

    private fun buildProMetricRow(m: MetricValue): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedRect(COLOR_SURFACE2, COLOR_BORDER, 12)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val header = horizontalRow(topMarginDp = 0)
        header.addView(
            bodyText(m.code, bold = true, sizeSp = 13f),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(availabilityBadge(m.availability))
        row.addView(header)

        val valueText = when {
            m.numericValue != null -> "${m.numericValue} ${m.unit.orEmpty()}".trim()
            m.rawValue != null && m.availability == AvailabilityStatus.AVAILABLE -> m.rawValue!!
            else -> "${m.availability.name}: ${m.limitationReason ?: "Unavailable"}"
        }
        row.addView(bodyText("Value: $valueText", sizeSp = 13f, topMarginDp = 3))
        row.addView(
            bodyText(
                "Source: ${m.source} | Flags: ${m.quality.joinToString(", ").ifEmpty { "NONE" }}",
                sizeSp = 11f,
                topMarginDp = 2,
                colorHex = COLOR_TEXT_SECONDARY
            )
        )
        return row
    }

    private fun formatMetricOneLine(m: MetricValue): String {
        val v = when {
            m.numericValue != null -> "${m.numericValue} ${m.unit.orEmpty()}".trim()
            m.rawValue != null && m.availability == AvailabilityStatus.AVAILABLE -> m.rawValue!!
            else -> m.availability.name
        }
        return "• ${m.code}: $v [${m.source}]"
    }

    private fun stepLabel(step: ProbeStep): String = when (step) {
        ProbeStep.IDLE -> getString(R.string.step_idle)
        ProbeStep.COLLECTING_RADIO -> getString(R.string.step_collecting_radio)
        ProbeStep.MEASURING_DNS -> getString(R.string.step_dns)
        ProbeStep.MEASURING_LATENCY -> getString(R.string.step_latency)
        ProbeStep.MEASURING_THROUGHPUT -> getString(R.string.step_throughput)
        ProbeStep.MEASURING_UPLOAD -> getString(R.string.step_upload)
        ProbeStep.EVALUATING_RULES -> getString(R.string.step_evaluating)
    }

    private fun buildLiveMonitorCard(): View {
        val card = createCard()
        val topRow = horizontalRow(topMarginDp = 0)
        topRow.addView(
            cardTitle(getString(R.string.live_monitor_title)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        topRow.addView(pillLabel("60s • ≥2s", palette.accentSoft, palette.accent))
        card.addView(topRow)
        card.addView(bodyText(getString(R.string.live_monitor_desc), sizeSp = 12f, topMarginDp = 4, colorHex = COLOR_TEXT_SECONDARY))

        val chart = SignalChartView(this).apply {
            lineColor = Color.parseColor(palette.accent)
            gridColor = Color.parseColor(palette.line)
            if (liveSignalSeries.size >= 2) {
                points = liveSignalSeries.toList()
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(96)
            ).apply { topMargin = dp(10) }
        }
        liveChartView = chart
        card.addView(chart)

        val statusTv = bodyText("", sizeSp = 13f, bold = true, topMarginDp = 8, colorHex = palette.accent)
        val snapshotTv = bodyText("", sizeSp = 12f, topMarginDp = 4, colorHex = COLOR_TEXT_SECONDARY)
        val toggleBtn = primaryButton("") {
            if (liveMonitor.isRunning) {
                liveMonitor.stop()
            } else {
                liveMonitor.start(activityScope) { st ->
                    runOnUiThread {
                        liveMonitorState = st
                        updateLiveMonitorCardUi()
                    }
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        liveStatusText = statusTv
        liveSnapshotText = snapshotTv
        liveToggleBtn = toggleBtn

        card.addView(statusTv)
        card.addView(snapshotTv)
        card.addView(toggleBtn)
        updateLiveMonitorCardUi()
        return card
    }

    private fun updateLiveMonitorCardUi() {
        val statusTv = liveStatusText ?: return
        val snapshotTv = liveSnapshotText ?: return
        val toggleBtn = liveToggleBtn ?: return
        val state = liveMonitorState

        statusTv.text = when {
            state.isRunning -> getString(
                R.string.live_monitor_running_fmt,
                state.remainingSeconds,
                state.maxDurationSeconds,
                state.sampleCount
            )
            state.stoppedByCap -> getString(R.string.live_monitor_capped_fmt, state.sampleCount)
            else -> getString(R.string.live_monitor_idle)
        }

        val snap = state.latestSnapshot
        if (snap == null) {
            snapshotTv.visibility = View.GONE
        } else {
            snapshotTv.visibility = View.VISIBLE
            val sigMetric = snap.metrics.firstOrNull {
                it.code in setOf("NR_SS_RSRP", "LTE_RSRP", "WIFI_RSSI") && it.numericValue != null
            }
            val sigVal = sigMetric?.numericValue
            if (sigVal != null) {
                val normalized = ((sigVal + 120.0) / 80.0).toFloat().coerceIn(0.1f, 0.95f)
                liveSignalSeries.add(normalized)
                if (liveSignalSeries.size > 20) liveSignalSeries.removeAt(0)
                if (liveSignalSeries.size >= 2) {
                    liveChartView?.points = liveSignalSeries.toList()
                }
            }
            val sigText = sigMetric?.let { "${it.code}: ${it.numericValue!!.toInt()} ${it.unit.orEmpty()}" }
                ?: getString(R.string.res_na)
            snapshotTv.text = "${snap.transport.name} • ${snap.radioTechnology?.name ?: getString(R.string.home_unknown)} • $sigText"
        }

        if (state.isRunning) {
            toggleBtn.text = getString(R.string.live_monitor_stop)
            toggleBtn.background = roundedRect(COLOR_DANGER, COLOR_DANGER, 12)
        } else {
            toggleBtn.text = getString(R.string.live_monitor_start)
            toggleBtn.background = FutureDrawables.primaryButtonGradient(this, 12)
        }
    }

    private fun buildPersonalBaselineCard(record: StoredSessionRecord): View {
        val baseline = PersonalBaselineCalculator.compute(
            current = record,
            history = cachedHistory
        )
        val card = createCard()
        card.addView(cardTitle(getString(R.string.baseline_card_title)))

        if (baseline.status == BaselineComparisonStatus.INSUFFICIENT_HISTORY) {
            card.addView(
                bodyText(
                    getString(
                        R.string.baseline_need_more_fmt,
                        baseline.transport.name,
                        baseline.sampleCount,
                        baseline.minSamplesRequired
                    ),
                    sizeSp = 13f,
                    topMarginDp = 6,
                    colorHex = COLOR_TEXT_SECONDARY
                )
            )
            return card
        }

        val (statusText, bgHex, fgHex) = when (baseline.status) {
            BaselineComparisonStatus.ABOVE_BASELINE ->
                Triple(getString(R.string.baseline_status_above), COLOR_OK_BG, COLOR_OK_TEXT)
            BaselineComparisonStatus.BELOW_BASELINE ->
                Triple(getString(R.string.baseline_status_below), COLOR_BAD_BG, COLOR_BAD_TEXT)
            else ->
                Triple(getString(R.string.baseline_status_near), COLOR_INFO_BG, COLOR_INFO_TEXT)
        }

        val badgeRow = horizontalRow(topMarginDp = 6)
        badgeRow.addView(pillLabel(statusText, bgHex, fgHex))
        card.addView(badgeRow)
        card.addView(
            bodyText(
                getString(R.string.baseline_samples_fmt, baseline.sampleCount, baseline.transport.name),
                sizeSp = 12f,
                topMarginDp = 6,
                colorHex = COLOR_TEXT_SECONDARY
            )
        )

        val na = getString(R.string.res_na)
        val dlSummary = baseline.medianDownloadMbps?.let { med ->
            val delta = baseline.downloadDeltaPct?.let { String.format(Locale.US, " (%+.1f%%)", it) }.orEmpty()
            String.format(Locale.US, "%.2f Mbps%s", med, delta)
        } ?: na
        val rttSummary = baseline.medianLatencyMs?.let { med ->
            val delta = baseline.latencyDeltaMs?.let { String.format(Locale.US, " (%+.0f ms)", it) }.orEmpty()
            String.format(Locale.US, "%.0f ms%s", med, delta)
        } ?: na
        val sigSummary = baseline.medianSignalDbm?.let { med ->
            val delta = baseline.signalDeltaDbm?.let { String.format(Locale.US, " (%+.0f dBm)", it) }.orEmpty()
            String.format(Locale.US, "%.0f dBm%s", med, delta)
        } ?: na

        card.addView(keyValueRow(getString(R.string.baseline_median_dl), dlSummary))
        card.addView(keyValueRow(getString(R.string.baseline_median_rtt), rttSummary))
        card.addView(keyValueRow(getString(R.string.baseline_median_signal), sigSummary))
        return card
    }

    private fun buildMultiEndpointComparisonCard(record: StoredSessionRecord): View? {
        val result = MultiEndpointSessionHelper.evaluate(record, cachedHistory)
        if (result.verdict == MultiEndpointVerdict.INSUFFICIENT_ENDPOINTS) {
            return null
        }

        val card = createCard()
        card.addView(cardTitle(getString(R.string.multi_ep_card_title)))

        val (badgeText, bgHex, fgHex) = when (result.verdict) {
            MultiEndpointVerdict.CONSISTENT_ACROSS_ENDPOINTS ->
                Triple(getString(R.string.multi_ep_verdict_consistent), COLOR_OK_BG, COLOR_OK_TEXT)
            MultiEndpointVerdict.ACCESS_NETWORK_OR_LOCAL_BOTTLENECK ->
                Triple(getString(R.string.multi_ep_verdict_local_bottleneck), COLOR_BAD_BG, COLOR_BAD_TEXT)
            MultiEndpointVerdict.REMOTE_PATH_OR_ENDPOINT_BIAS ->
                Triple(getString(R.string.multi_ep_verdict_remote_bias), COLOR_WARN_BG, COLOR_WARN_TEXT)
            MultiEndpointVerdict.INSUFFICIENT_ENDPOINTS -> return null
        }

        val badgeRow = horizontalRow(topMarginDp = 6)
        badgeRow.addView(pillLabel(badgeText, bgHex, fgHex))
        card.addView(badgeRow)
        card.addView(
            bodyText(
                getString(R.string.multi_ep_summary_fmt, result.endpoints.size),
                sizeSp = 12f,
                topMarginDp = 6,
                colorHex = COLOR_TEXT_SECONDARY
            )
        )

        val na = getString(R.string.res_na)
        val ratioText = result.downloadRatioMaxToMin?.let { String.format(Locale.US, "%.2fx", it) } ?: na
        val spreadText = result.latencySpreadMs?.let { String.format(Locale.US, "%.0f ms", it) } ?: na
        card.addView(keyValueRow(getString(R.string.multi_ep_dl_ratio), ratioText))
        card.addView(keyValueRow(getString(R.string.multi_ep_rtt_spread), spreadText))
        return card
    }

    private fun buildCloudBackendSettingsCard(): View {
        val card = createCard()
        card.addView(cardTitle(getString(R.string.settings_cloud_section)))
        card.addView(
            bodyText(
                getString(R.string.settings_backend_url_label),
                sizeSp = 12f,
                topMarginDp = 6,
                colorHex = COLOR_TEXT_SECONDARY
            )
        )

        val urlInput = EditText(this).apply {
            setText(preferences.backendBaseUrl)
            hint = getString(R.string.settings_backend_url_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor(COLOR_TEXT_PRIMARY))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedRect(COLOR_SURFACE2, COLOR_BORDER, 12)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        card.addView(urlInput)

        val urlBtnRow = horizontalRow(topMarginDp = 8)
        urlBtnRow.addView(
            primaryButton(getString(R.string.settings_backend_save)) {
                val entered = urlInput.text?.toString()?.trim().orEmpty()
                if (entered.isEmpty() ||
                    entered.startsWith("http://", ignoreCase = true) ||
                    entered.startsWith("https://", ignoreCase = true)
                ) {
                    preferences.backendBaseUrl = entered
                    Toast.makeText(this, getString(R.string.settings_backend_saved), Toast.LENGTH_SHORT).show()
                    renderCurrentTab()
                } else {
                    Toast.makeText(this, getString(R.string.settings_backend_invalid), Toast.LENGTH_SHORT).show()
                }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply { marginEnd = dp(6) }
        )
        urlBtnRow.addView(
            secondaryButton(getString(R.string.settings_backend_clear)) {
                preferences.backendBaseUrl = ""
                Toast.makeText(this, getString(R.string.settings_backend_saved), Toast.LENGTH_SHORT).show()
                renderCurrentTab()
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f)
        )
        card.addView(urlBtnRow)

        val toggleRow = horizontalRow(topMarginDp = 12)
        toggleRow.addView(
            bodyText(getString(R.string.settings_cloud_ai_toggle), bold = true, sizeSp = 13f),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val cloudAiSwitch = SwitchCompat(this).apply {
            isChecked = preferences.cloudAiEnabled
            contentDescription = getString(R.string.settings_cloud_ai_toggle)
            setOnCheckedChangeListener { buttonView, isChecked ->
                if (isChecked && !preferences.isConsentGranted(ConsentPurpose.AI_EXTERNAL_EXPLANATION)) {
                    buttonView.isChecked = false
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.settings_cloud_ai_need_consent),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    preferences.cloudAiEnabled = isChecked
                }
            }
        }
        toggleRow.addView(cloudAiSwitch)
        card.addView(toggleRow)

        card.addView(
            bodyText(
                getString(R.string.settings_cloud_ai_note),
                sizeSp = 12f,
                topMarginDp = 4,
                colorHex = COLOR_TEXT_SECONDARY
            )
        )
        return card
    }

    private fun formatTriStateBool(v: Boolean?): String = when (v) {
        true -> getString(R.string.home_yes)
        false -> getString(R.string.home_no)
        null -> getString(R.string.home_unknown)
    }

    private fun sectionHeader(title: String, subtitle: String?): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        box.addView(bodyText(title, sizeSp = 20f, bold = true))
        if (!subtitle.isNullOrBlank()) {
            box.addView(bodyText(subtitle, sizeSp = 13f, topMarginDp = 2, colorHex = COLOR_TEXT_SECONDARY))
        }
        return box
    }

    private fun createCard(fillColor: String? = null, strokeColor: String = COLOR_BORDER): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = if (fillColor == null) {
                FutureDrawables.cardGradient(this@MainActivity, palette, 18)
            } else {
                roundedRect(fillColor, strokeColor, 18)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

    private fun cardTitle(text: String, colorHex: String = COLOR_TEXT_PRIMARY): TextView =
        bodyText(text, sizeSp = 16f, bold = true, colorHex = colorHex)

    private fun tierLabel(text: String): TextView =
        bodyText(text, sizeSp = 11.5f, bold = true, colorHex = palette.accent)

    private fun bodyText(
        text: String,
        sizeSp: Float = 14f,
        bold: Boolean = false,
        topMarginDp: Int = 0,
        colorHex: String = COLOR_TEXT_PRIMARY
    ): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(Color.parseColor(colorHex))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (topMarginDp > 0) {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(topMarginDp) }
        }
    }

    private fun keyValueRow(label: String, value: String): View {
        val row = horizontalRow(topMarginDp = 6)
        row.addView(
            bodyText(label, sizeSp = 13f, colorHex = COLOR_TEXT_SECONDARY),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(
            bodyText(value, sizeSp = 13f, bold = true).apply { gravity = Gravity.END },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f)
        )
        return row
    }

    private fun horizontalRow(topMarginDp: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(topMarginDp) }
    }

    private fun statusBadge(status: OverallStatus): TextView {
        val (bg, fg) = when (status) {
            OverallStatus.GOOD -> COLOR_OK_BG to COLOR_OK_TEXT
            OverallStatus.DEGRADED, OverallStatus.PARTIAL -> COLOR_WARN_BG to COLOR_WARN_TEXT
            OverallStatus.POOR -> COLOR_BAD_BG to COLOR_BAD_TEXT
            OverallStatus.INSUFFICIENT_EVIDENCE -> COLOR_INFO_BG to COLOR_INFO_TEXT
        }
        return pillLabel(status.name, bg, fg)
    }

    private fun availabilityBadge(status: AvailabilityStatus): TextView {
        val (bg, fg) = when (status) {
            AvailabilityStatus.AVAILABLE -> COLOR_OK_BG to COLOR_OK_TEXT
            AvailabilityStatus.PERMISSION_REQUIRED, AvailabilityStatus.TEMPORARILY_UNAVAILABLE ->
                COLOR_WARN_BG to COLOR_WARN_TEXT
            AvailabilityStatus.OS_RESTRICTED, AvailabilityStatus.DEVICE_UNSUPPORTED ->
                COLOR_BAD_BG to COLOR_BAD_TEXT
            AvailabilityStatus.NOT_APPLICABLE -> COLOR_INFO_BG to COLOR_INFO_TEXT
        }
        return pillLabel(status.name, bg, fg)
    }

    private fun pillLabel(text: String, bgHex: String, fgHex: String): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(Color.parseColor(fgHex))
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = FutureDrawables.rounded(this@MainActivity, bgHex, null, 20)
    }

    private fun primaryButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        stateListAnimator = null
        minHeight = dp(46)
        minimumHeight = dp(46)
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        background = FutureDrawables.primaryButtonGradient(this@MainActivity, 12)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        setOnClickListener { onClick() }
    }

    private fun secondaryButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        stateListAnimator = null
        minHeight = dp(46)
        minimumHeight = dp(46)
        setTextColor(Color.parseColor(COLOR_TEXT_PRIMARY))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        background = roundedRect(COLOR_SURFACE2, COLOR_BORDER, 12)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setOnClickListener { onClick() }
    }

    private fun dangerButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        stateListAnimator = null
        minHeight = dp(46)
        minimumHeight = dp(46)
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.DEFAULT_BOLD
        background = roundedRect("#DC2626", "#EF4444", 12)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setOnClickListener { onClick() }
    }

    private fun selectablePillButton(label: String, selected: Boolean, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            stateListAnimator = null
            minHeight = dp(44)
            minimumHeight = dp(44)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(if (selected) Color.WHITE else Color.parseColor(COLOR_TEXT_PRIMARY))
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = if (selected) {
                FutureDrawables.primaryButtonGradient(this@MainActivity, 11)
            } else {
                roundedRect(COLOR_SURFACE2, COLOR_BORDER, 11)
            }
            setPadding(dp(10), dp(9), dp(10), dp(9))
            setOnClickListener { onClick() }
        }

    private fun roundedRect(fillColor: String, strokeColor: String, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillColor))
            setStroke(dp(1), Color.parseColor(strokeColor))
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
}
