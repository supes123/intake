package uk.co.destra.intakebridge

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * Opened by the Intake Ledger web app through an intent:// link. Transparent: it writes the
 * days it was given to Health Connect, shows a short toast, and closes, returning the user to
 * the web app. Asks for Health Connect permission the first time.
 */
class SyncActivity : ComponentActivity() {

    private var pendingPayload: String? = null
    private lateinit var askPermissions: ActivityResultLauncher<Set<String>>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askPermissions = registerForActivityResult(
            PermissionController.createRequestPermissionResultContract()
        ) { granted ->
            if (granted.containsAll(HealthWriter.PERMISSIONS)) write()
            else done("Samsung Health sync needs permission to write nutrition and exercise.")
        }
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val payload = intent?.getStringExtra("payload")
            ?: intent?.data?.getQueryParameter("payload")
        if (payload.isNullOrBlank()) { done("Nothing to sync."); return }
        if (HealthWriter.available(this) != HealthConnectClient.SDK_AVAILABLE) {
            done("Health Connect isn't available on this phone."); return
        }
        pendingPayload = payload
        val client = HealthConnectClient.getOrCreate(this)
        lifecycleScope.launch {
            val granted = client.permissionController.getGrantedPermissions()
            if (granted.containsAll(HealthWriter.PERMISSIONS)) write()
            else askPermissions.launch(HealthWriter.PERMISSIONS)
        }
    }

    private fun write() {
        val payload = pendingPayload ?: return done("Nothing to sync.")
        val client = HealthConnectClient.getOrCreate(this)
        lifecycleScope.launch {
            try {
                val r = HealthWriter.writeDays(client, HealthWriter.decode(payload))
                val what = buildList {
                    if (r.foods > 0) add("${r.foods} food item${if (r.foods == 1) "" else "s"}")
                    if (r.workouts > 0) add("${r.workouts} workout${if (r.workouts == 1) "" else "s"}")
                }.joinToString(" and ").ifBlank { "day cleared" }
                done("Samsung Health: $what synced for ${r.days} day${if (r.days == 1) "" else "s"}.")
            } catch (e: Exception) {
                done("Samsung Health sync failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun done(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        finish()
    }
}
