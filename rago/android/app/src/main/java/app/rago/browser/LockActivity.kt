package app.rago.browser

import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import app.rago.browser.databinding.ActivityLockBinding
import java.security.MessageDigest

/** PIN hashing shared by LockActivity (verify) and Settings (set). */
object PinUtil {
    fun hash(pin: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(pin.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun verify(pin: String): Boolean {
        val stored = RagoPrefs.pinHash() ?: return false
        return stored == hash(pin)
    }
}

/**
 * PIN lock screen — Soul's app-lock equivalent. Launched by MainActivity
 * when lockEnabled is on; 5 wrong tries impose a cooldown. Biometric
 * unlock via androidx.biometric when enabled + available.
 */
class LockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLockBinding
    private val entered = StringBuilder()
    private var attempts = 5
    private var lockedOut = false
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!RagoPrefs.hasPin()) { finish(); return }
        binding = ActivityLockBinding.inflate(layoutInflater)
        setContentView(binding.root)
        buildPad()
        renderDots()
        wireBioButton()
        binding.lockForgotBtn.setOnClickListener { showForgot() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildPad() {
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "✕")
        keys.forEachIndexed { index, label ->
            val row = index / 3; val col = index % 3
            val btn = TextView(this).apply {
                text = label
                textSize = 22f
                gravity = Gravity.CENTER
                setTextColor(0xFFEEF2FF.toInt())
                background = getDrawable(R.drawable.chip_bg)
                isClickable = true
                setOnClickListener { onKey(label) }
                setOnLongClickListener {
                    if (label == "⌫") { entered.clear(); renderDots() }
                    true
                }
            }
            val lp = GridLayout.LayoutParams(GridLayout.spec(row), GridLayout.spec(col)).apply {
                width = dp(76); height = dp(76)
                setMargins(dp(10), dp(10), dp(10), dp(10))
            }
            binding.pinPad.addView(btn, lp)
        }
    }

    private fun onKey(key: String) {
        if (lockedOut) return
        when (key) {
            "⌫" -> if (entered.isNotEmpty()) entered.deleteCharAt(entered.length - 1)
            "✕" -> entered.clear()
            else -> if (entered.length < 6) entered.append(key)
        }
        renderDots()
        if (entered.length >= 4) {
            val pin = entered.toString()
            if (PinUtil.verify(pin)) {
                unlock()
            } else if (entered.length == 6) {
                wrongPin()
            }
        }
    }

    private fun renderDots() {
        val container = binding.pinDots
        container.removeAllViews()
        val total = maxOf(4, entered.length)
        for (i in 0 until total) {
            container.addView(TextView(this).apply {
                text = if (i < entered.length) "●" else "○"
                textSize = 20f
                setTextColor(if (i < entered.length) 0xFF7C5CFF.toInt() else 0xFF54679B.toInt())
                setPadding(dp(8), 0, dp(8), 0)
            })
        }
    }

    private fun wrongPin() {
        entered.clear()
        renderDots()
        attempts--
        if (attempts <= 0) {
            lockedOut = true
            binding.lockMsg.text = "Too many wrong tries — wait 15 seconds…"
            binding.lockTitle.text = "Locked out"
            handler.postDelayed({
                lockedOut = false
                attempts = 5
                binding.lockMsg.text = "Enter your PIN to continue"
                binding.lockTitle.text = "RAGO is locked"
            }, 15_000)
        } else {
            binding.lockMsg.text = "Wrong PIN — $attempts attempt(s) left"
        }
    }

    private fun unlock() {
        setResult(RESULT_OK)
        finish()
    }

    private fun wireBioButton() {
        val btn = binding.lockBioBtn
        if (!RagoPrefs.bool("biometric", true)) { btn.visibility = View.GONE; return }
        try {
            val bm = BiometricManager.from(this)
            val can = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            if (can != BiometricManager.BIOMETRIC_SUCCESS) { btn.visibility = View.GONE; return }
        } catch (_: Exception) {
            btn.visibility = View.GONE; return
        }
        btn.setOnClickListener { promptBiometric() }
    }

    private fun promptBiometric() {
        val prompt = BiometricPrompt(
            this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlock()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    Toast.makeText(this@LockActivity, errString, Toast.LENGTH_SHORT).show()
                }
                override fun onAuthenticationFailed() {
                    binding.lockMsg.text = "Biometric didn't match — try PIN"
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock RAGO")
            .setSubtitle("Use your fingerprint or face")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText("Use PIN")
            .build()
        try { prompt.authenticate(info) } catch (_: Exception) { }
    }

    private fun showForgot() {
        AlertDialog.Builder(this)
            .setTitle("Forgot PIN?")
            .setMessage("Anyone holding this unlocked device can clear the PIN. Clearing removes the lock but keeps bookmarks, history and passwords.")
            .setPositiveButton("Clear PIN") { _, _ ->
                RagoPrefs.setPinHash(null)
                Toast.makeText(this, "PIN cleared", Toast.LENGTH_LONG).show()
                setResult(RESULT_OK)
                finish()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
