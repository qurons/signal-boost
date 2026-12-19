package ai.signalboost.probe

import ai.signalboost.contracts.CapabilityProbeEngine
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * SBA-0001 Phase 0 Android Capability Probe Activity.
 * - Explains optional permissions BEFORE showing the OS dialog (FR-CAP-001).
 * - Runs probe cleanly even if all optional permissions are denied (FR-CAP-003).
 * - Exports sanitized capability & snapshot JSON for docs/phase0/OEM_DEVICE_MATRIX.md.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var outputView: TextView
    private var latestJson: String = ""
    private val uiScope = CoroutineScope(Dispatchers.Main + Job())
    private val prettyJson = Json { prettyPrint = true; encodeDefaults = true }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        runProbe()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val padding = (16 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }

        val title = TextView(this).apply {
            text = getString(R.string.probe_subtitle)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
        }

        val eduTitle = TextView(this).apply {
            text = getString(R.string.permission_edu_title)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, padding, 0, 4)
        }

        val eduBody = TextView(this).apply {
            text = getString(R.string.permission_edu_body)
            textSize = 13f
            setPadding(0, 0, 0, padding)
        }

        val grantButton = Button(this).apply {
            text = getString(R.string.btn_grant_optional)
            setOnClickListener {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_PHONE_STATE,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    )
                )
            }
        }

        val probeButton = Button(this).apply {
            text = getString(R.string.btn_run_probe)
            setOnClickListener { runProbe() }
        }

        val copyButton = Button(this).apply {
            text = getString(R.string.btn_copy_json)
            setOnClickListener {
                if (latestJson.isNotBlank()) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("SignalBoost G0 Probe JSON", latestJson))
                    Toast.makeText(this@MainActivity, getString(R.string.copied_toast), Toast.LENGTH_SHORT).show()
                }
            }
        }

        outputView = TextView(this).apply {
            text = getString(R.string.status_ready)
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(0, padding, 0, padding)
        }

        container.addView(title)
        container.addView(eduTitle)
        container.addView(eduBody)
        container.addView(grantButton)
        container.addView(probeButton)
        container.addView(copyButton)
        container.addView(outputView)

        setContentView(ScrollView(this).apply { addView(container) })

        // SBA-0002 automation: run the probe immediately on launch so headless
        // emulator runs (am start -> poll report file) need no UI interaction.
        runProbe()
    }

    private fun runProbe() {
        val engine = CapabilityProbeEngine(
            telephonyGateway = RealAndroidTelephonyGateway(applicationContext),
            connectivityGateway = RealAndroidConnectivityGateway(applicationContext)
        )
        uiScope.launch {
            val jsonOutput = withContext(Dispatchers.IO) {
                val report = engine.runFullProbe()
                val json = prettyJson.encodeToString(report)
                // Persist for automated G0 evidence collection (adb run-as pull
                // into docs/phase0/OEM_DEVICE_MATRIX.md, SBA-0002 DEV-00 row).
                try {
                    applicationContext.openFileOutput(REPORT_FILE_NAME, Context.MODE_PRIVATE)
                        .use { it.write(json.toByteArray(Charsets.UTF_8)) }
                } catch (_: Throwable) {
                    // File export must never break the interactive probe flow.
                }
                json
            }
            latestJson = jsonOutput
            outputView.text = jsonOutput
        }
    }

    companion object {
        const val REPORT_FILE_NAME = "capability_probe_report.json"
    }
}
