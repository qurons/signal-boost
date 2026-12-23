package ai.signalboost.app

import ai.signalboost.app.ui.ScoreRingView
import ai.signalboost.app.ui.SignalChartView
import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * Instrumentation regression suite for the SignalBoost Future Intelligence UI.
 * Runs headlessly in apksim (Docker, no KVM) on every CI push.
 */
@RunWith(AndroidJUnit4::class)
class FutureUiNavigationInstrumentationTest {

    @Before
    fun resetPreferences() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(AppPreferences.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun futureUi_homeRendersScoreRingAndSignalChartAndAllTabsNavigateCleanly() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.window.decorView.rootView

                // Home tab must render Future Intelligence ScoreRingView and SignalChartView
                assertTrue(
                    "Expected ScoreRingView on Home tab",
                    findViews(root, ScoreRingView::class.java).isNotEmpty()
                )
                assertTrue(
                    "Expected SignalChartView on Home tab",
                    findViews(root, SignalChartView::class.java).isNotEmpty()
                )

                // Navigate through Diagnose, History, Settings, and back to Home
                val tabs = listOf(
                    activity.getString(R.string.nav_diagnose),
                    activity.getString(R.string.nav_history),
                    activity.getString(R.string.nav_settings),
                    activity.getString(R.string.nav_home)
                )
                for (tabLabel in tabs) {
                    val btn = findViews(root, Button::class.java)
                        .firstOrNull { it.text?.toString() == tabLabel }
                    assertNotNull("Expected bottom nav button '$tabLabel'", btn)
                    btn!!.performClick()
                    assertTrue(
                        "Expected visible buttons after switching to '$tabLabel'",
                        findViews(root, Button::class.java).any { it.visibility == View.VISIBLE }
                    )
                }
            }
        }
    }

    @Test
    fun futureUi_appearanceDefaultsDarkAndSwitchesToLight() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AppPreferences(ctx)
        assertTrue("Future Intelligence Dark theme must be enabled by default", prefs.darkThemeEnabled)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.window.decorView.rootView
                val settingsLabel = activity.getString(R.string.nav_settings)
                val settingsBtn = findViews(root, Button::class.java)
                    .first { it.text?.toString() == settingsLabel }
                settingsBtn.performClick()

                val lightLabel = activity.getString(R.string.settings_theme_light)
                val lightBtn = findViews(root, Button::class.java)
                    .firstOrNull { it.text?.toString() == lightLabel }
                assertNotNull("Expected Light Mode button in Settings", lightBtn)
                lightBtn!!.performClick()
            }
        }

        assertFalse("darkThemeEnabled must persist false after selecting Light Mode", prefs.darkThemeEnabled)
    }

    @Test
    fun futureUi_localizedStringsAcrossEnUzRuHaveZeroMojibake() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val badTokens = listOf("вЂ", "в‰", "Р ", "Р¡", "â€", "â‰")
        val keys = listOf(
            R.string.settings_lang_ru,
            R.string.live_monitor_idle,
            R.string.step_collecting_radio,
            R.string.settings_theme_section,
            R.string.settings_theme_dark,
            R.string.settings_theme_light,
            R.string.home_ai_insight_tag
        )

        for (lang in listOf("en", "uz", "ru")) {
            val cfg = Configuration(base.resources.configuration)
            cfg.setLocale(Locale.forLanguageTag(lang))
            val localized = base.createConfigurationContext(cfg)
            for (resId in keys) {
                val value = localized.getString(resId)
                assertTrue("String $resId in $lang must be non-blank", value.isNotBlank())
                for (bad in badTokens) {
                    assertFalse("Mojibake '$bad' detected in $lang string: $value", value.contains(bad))
                }
            }
        }
    }

    @Test
    fun futureUi_aiAssistantOpensAndAnswersQuickQuestion() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.window.decorView.rootView
                val openLabel = activity.getString(R.string.ai_open_assistant)
                val openBtn = findViews(root, Button::class.java)
                    .firstOrNull { it.text?.toString() == openLabel }
                assertNotNull("Expected Open AI Assistant button on Home tab", openBtn)
                openBtn!!.performClick()

                val q2Text = "${activity.getString(R.string.ai_quick_q2)} →"
                val q2Btn = findViews(root, Button::class.java)
                    .firstOrNull { it.text?.toString() == q2Text }
                assertNotNull("Expected quick question chip '$q2Text' on AI Assistant screen", q2Btn)
                q2Btn!!.performClick()

                val allText = findViews(root, android.widget.TextView::class.java)
                    .joinToString(" ") { it.text?.toString().orEmpty() }
                assertTrue("Expected evidence-grounded assistant reply mentioning Transport", allText.contains("Transport="))
            }
        }
    }

    private fun <T : View> findViews(root: View, type: Class<T>): List<T> {
        val out = mutableListOf<T>()
        fun walk(v: View) {
            if (type.isInstance(v)) out += type.cast(v)!!
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
        return out
    }
}
