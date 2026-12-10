package uk.co.destra.intakebridge

import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity

/** Shown by Health Connect when you ask why this app wants access. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        setContentView(ScrollView(this).apply {
            addView(TextView(this@PrivacyActivity).apply {
                setPadding(pad, pad * 2, pad, pad)
                textSize = 16f
                text = "Intake Bridge privacy\n\n" +
                    "Intake Bridge only writes data. It writes the nutrition and exercise you log in " +
                    "Intake Ledger into Health Connect so that apps you choose, such as Samsung Health, " +
                    "can show it. It never reads your health data, has no internet access of its own, " +
                    "and sends nothing anywhere. Removing it, or revoking its permission in Health " +
                    "Connect, stops it immediately."
            })
        })
    }
}
