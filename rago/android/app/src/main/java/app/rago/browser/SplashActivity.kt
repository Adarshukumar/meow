package app.rago.browser

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import app.rago.browser.databinding.ActivitySplashBinding

/**
 * Opening animation (launcher entry): logo tile springs in with expanding
 * rings, wordmark + tagline fade up, dots pulse — then routes to the
 * first-run welcome (once) or straight into MainActivity, forwarding the
 * original intent (deep links / shares arrive via SplashActivity).
 * Tap anywhere to skip. On Android 12+ the system splash (values-v31
 * theme) covers the first frame; this activity continues the motion.
 */
class SplashActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySplashBinding
    private var navigated = false
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySplashBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val logo = binding.splashLogo
        logo.scaleX = 0.4f; logo.scaleY = 0.4f; logo.alpha = 0f
        binding.splashRing1.alpha = 0.55f
        binding.splashRing2.alpha = 0f
        binding.splashWord.alpha = 0f; binding.splashWord.translationY = 28f
        binding.splashTag.alpha = 0f

        logo.animate().scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(520).setInterpolator(OvershootInterpolator(2f)).start()
        pulseRing(binding.splashRing1, 60)
        pulseRing(binding.splashRing2, 340)
        binding.splashWord.animate().alpha(1f).translationY(0f)
            .setStartDelay(220).setDuration(420).start()
        binding.splashTag.animate().alpha(1f).setStartDelay(500).setDuration(420).start()
        pulseDots()

        binding.splashRoot.setOnClickListener { navigate() }
        handler.postDelayed({ navigate() }, 1600)
    }

    private fun pulseRing(view: android.view.View, delay: Long) {
        view.animate().scaleX(1.85f).scaleY(1.85f).alpha(0f)
            .setStartDelay(delay).setDuration(950).start()
    }

    private fun pulseDots() {
        val row = binding.splashDots
        for (i in 0 until row.childCount) {
            val dot = row.getChildAt(i) as? TextView ?: continue
            val animator = ValueAnimator.ofFloat(0.25f, 1f).apply {
                duration = 340
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                startDelay = (i * 170).toLong()
                addUpdateListener { dot.alpha = it.animatedValue as Float }
            }
            animator.start()
        }
    }

    private fun navigate() {
        if (navigated) return
        navigated = true
        handler.removeCallbacksAndMessages(null)
        if (!RagoPrefs.bool("welcomeDone", false)) {
            startActivity(Intent(this, WelcomeActivity::class.java))
        } else {
            val target = Intent(this, MainActivity::class.java)
            intent.action?.let { target.action = it }
            intent.data?.let { target.data = it }
            intent.extras?.let { target.putExtras(it) }
            startActivity(target)
        }
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
