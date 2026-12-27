package app.rago.browser

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import app.rago.browser.databinding.ActivityWelcomeBinding
import com.google.android.material.card.MaterialCardView

/**
 * First-run setup (BareWelcomeOverlay parity): Quick start vs Advanced
 * quieter defaults. Sets the search engine + adblock pref, marks welcome
 * done, and continues into the browser. Replayable from
 * Settings → Rago → "Replay welcome setup".
 */
class WelcomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWelcomeBinding
    private var mode = "quick"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWelcomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        select("quick")
        binding.welcomeQuick.setOnClickListener { select("quick") }
        binding.welcomeAdvanced.setOnClickListener { select("advanced") }
        binding.welcomeContinue.setOnClickListener { finishSetup() }
    }

    private fun select(choice: String) {
        mode = choice
        val accent = 0xFF7C5CFF.toInt()
        val idle = 0xFF26334D.toInt()
        (binding.welcomeQuick as MaterialCardView).strokeColor =
            if (choice == "quick") accent else idle
        (binding.welcomeAdvanced as MaterialCardView).strokeColor =
            if (choice == "advanced") accent else idle
    }

    private fun finishSetup() {
        RagoPrefs.setStr("engine", if (mode == "quick") "google" else "duckduckgo")
        RagoPrefs.setBool("adblock", binding.welcomeAdblock.isChecked)
        RagoPrefs.setBool("welcomeDone", true)
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
