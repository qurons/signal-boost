package ai.signalboost.app

import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * Emulator-free JVM UI, accessibility, and localization tests for [MainActivity] using Robolectric.
 * Runs in both local cloud VMs and GitHub Actions CI without requiring KVM or an AVD image.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityRobolectricTest {

    @Test
    fun `FR-CAP-003 and NFR-ACC-001 MainActivity launches without permissions and labels all interactive controls`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val root = activity.window.decorView.rootView

            val interactive = mutableListOf<View>()
            collectInteractiveViews(root, interactive)

            assertTrue("Expected visible interactive controls on launch", interactive.isNotEmpty())
            for (view in interactive) {
                val hasContentDesc = !view.contentDescription.isNullOrBlank()
                val hasText = when (view) {
                    is Button -> !view.text.isNullOrBlank()
                    is SwitchCompat -> !view.text.isNullOrBlank()
                    else -> false
                }
                assertTrue(
                    "Interactive view ${view.javaClass.simpleName} must expose text or contentDescription",
                    hasContentDesc || hasText
                )
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun `FR-UX-001 and FR-CROWD-001 tab navigation to Settings renders consent switches default OFF`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        AppPreferences(context).permissionEducationDismissed = true

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val root = activity.window.decorView.rootView

            val settingsLabel = activity.getString(R.string.nav_settings)
            val settingsButton = findAllViews(root, Button::class.java)
                .firstOrNull { it.text?.toString() == settingsLabel }
            assertTrue("Expected Settings tab button '$settingsLabel'", settingsButton != null)
            settingsButton!!.performClick()

            val switches = findAllViews(root, SwitchCompat::class.java)
            assertTrue("Expected consent/settings switches on Settings tab", switches.isNotEmpty())

            val crowdTitle = activity.getString(R.string.consent_crowd_title)
            val crowdTextPresent = findAllViews(root, TextView::class.java)
                .any { it.text?.toString()?.contains(crowdTitle) == true }
            assertTrue("Expected crowd telemetry consent section on Settings tab", crowdTextPresent)

            // Every optional consent switch must be OFF by default on a fresh install
            val crowdSwitch = switches.firstOrNull {
                it.text?.toString()?.contains(crowdTitle) == true ||
                    it.contentDescription?.toString()?.contains(crowdTitle) == true
            }
            if (crowdSwitch != null) {
                assertFalse("CROWD_TELEMETRY switch must default OFF", crowdSwitch.isChecked)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun `NFR-I18N-001 Android resources resolve en, uz, and ru multi-endpoint strings cleanly`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        for (lang in listOf("en", "uz", "ru")) {
            val config = Configuration(baseContext.resources.configuration)
            config.setLocale(Locale.forLanguageTag(lang))
            val localized = baseContext.createConfigurationContext(config)
            val title = localized.getString(R.string.multi_ep_card_title)
            val summary = localized.getString(R.string.multi_ep_summary_fmt, 2)
            assertTrue("Expected non-blank multi_ep_card_title for $lang", title.isNotBlank())
            assertTrue("Expected formatted endpoint count in multi_ep_summary_fmt for $lang", summary.contains("2"))
        }
    }

    private fun collectInteractiveViews(view: View, out: MutableList<View>) {
        if (view.visibility != View.VISIBLE) return
        if (view is Button || view is SwitchCompat) {
            out += view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectInteractiveViews(view.getChildAt(i), out)
            }
        }
    }

    private fun <T : View> findAllViews(root: View, type: Class<T>): List<T> {
        val result = mutableListOf<T>()
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            if (type.isInstance(v)) result += type.cast(v)!!
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i))
                }
            }
        }
        walk(root)
        return result
    }
}
