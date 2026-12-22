package ai.signalboost.app

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.appcompat.widget.SwitchCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gate G3 on-device instrumentation test for FR-CAP-003 and NFR-ACC-001:
 * launches MainActivity without requiring optional radio permissions and verifies every
 * rendered interactive button/switch exposes an accessible text label or contentDescription.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityAccessibilityInstrumentationTest {

    @Test
    fun nfrAcc001_mainActivityLaunchesCleanlyAndLabelsInteractiveControls() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.window.decorView.rootView
                val interactive = mutableListOf<View>()
                collectInteractiveViews(root, interactive)

                assertTrue("Expected interactive controls on initial screen", interactive.isNotEmpty())
                for (view in interactive) {
                    val hasContentDesc = !view.contentDescription.isNullOrBlank()
                    val hasText = when (view) {
                        is Button -> !view.text.isNullOrBlank()
                        is SwitchCompat -> !view.text.isNullOrBlank()
                        else -> false
                    }
                    assertTrue(
                        "Interactive view ${view.javaClass.simpleName} must have text or contentDescription",
                        hasContentDesc || hasText
                    )
                }
            }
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
}
