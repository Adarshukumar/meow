package app.rago.browser

import android.app.Application
import android.webkit.WebView

/**
 * App-wide init (Soul's MainApp role): preferences, adblock host list,
 * WebView process settings. Kept deliberately light — heavy work is
 * per-tab inside WebEngine.
 */
class RagoApp : Application() {

    override fun onCreate() {
        super.onCreate()
        RagoPrefs.init(this)
        AdBlock.init(this)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        // Seed first-run bookmarks like Soul's fresh-install favorites.
        val db = RagoDb(this)
        if (db.bookmarks().isEmpty() && !RagoPrefs.raw().contains("seeded_v1")) {
            RagoPrefs.setBool("seeded_v1", true)
            listOf(
                "Wikipedia" to "https://www.wikipedia.org",
                "MDN Web Docs" to "https://developer.mozilla.org",
                "Internet Archive" to "https://archive.org",
                "Example Domain" to "https://example.com"
            ).forEach { (name, url) -> db.addBookmark(name, url) }
        }
    }
}
