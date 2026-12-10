package uk.co.destra.intakebridge

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** The screen you see if you open Intake Bridge from the launcher. */
class MainActivity : ComponentActivity() {

    private lateinit var status: TextView

    private val askPermissions = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = "Intake Bridge"
            textSize = 26f
        })
        root.addView(TextView(this).apply {
            text = "Copies what you log in Intake Ledger into Health Connect, so Samsung Health " +
                "shows your food and exercise. You don't need to open this app — Intake Ledger " +
                "calls it when you save. Turn it on in Intake Ledger under Settings → Samsung Health."
            textSize = 16f
            setPadding(0, pad / 2, 0, pad)
        })
        status = TextView(this).apply { textSize = 16f; setPadding(0, 0, 0, pad) }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "Grant Health Connect permission"
            setOnClickListener { askPermissions.launch(HealthWriter.PERMISSIONS) }
        })
        root.addView(Button(this).apply {
            text = "Open Intake Ledger"
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://supes123.github.io/intake/")))
            }
        })
        root.addView(TextView(this).apply {
            text = "In Samsung Health: Settings → Health Connect → allow it to read Nutrition and Exercise."
            textSize = 14f
            gravity = Gravity.START
            setPadding(0, pad, 0, 0)
        })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        when (HealthWriter.available(this)) {
            HealthConnectClient.SDK_AVAILABLE -> {
                val client = HealthConnectClient.getOrCreate(this)
                lifecycleScope.launch {
                    val ok = client.permissionController.getGrantedPermissions().containsAll(HealthWriter.PERMISSIONS)
                    status.text = if (ok) "✓ Ready — permission granted." else "Permission not granted yet."
                }
            }
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
                status.text = "Health Connect needs updating from the Play Store."
            else -> status.text = "Health Connect isn't available on this phone."
        }
    }
}
