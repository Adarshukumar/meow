package app.rago.browser

import android.app.Application
import android.webkit.WebView

/** App-wide init (Soul: MainApp). Keep it light: the heavy work is per-tab. */
class RagoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // One-time process-wide WebView settings.
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
    }
}
