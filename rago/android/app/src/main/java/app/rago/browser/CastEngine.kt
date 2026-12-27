package app.rago.browser

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Cast seam (Android). The web release casts through the Google Cast sender
 * SDK in Chrome/Edge today. The native build plugs the Cast Framework
 * (com.google.android.gms:play-services-cast-framework) in here:
 *  - CastContext.getSharedInstance(...) in RagoApp
 *  - EXTRA_CAST_MEDIA_URL / MIME extras into CastActivity → session load
 *  - media notifications owned by the framework
 *
 * Until that module is enabled, castNow() opens the best available media
 * target (the sniffed video URL) in the system handler and reports honestly
 * instead of pretending a session exists.
 */
// Kept dependency-free on purpose: enabling play-services-cast-framework is
// a one-line Gradle + manifest change documented in android/README.md, and
// this file is the single integration point.
object CastEngine {

    fun isEnabled(): Boolean = RagoPrefs.bool("castEnabled", true)

    fun statusText(currentMediaUrl: String?): String =
        if (currentMediaUrl.isNullOrBlank()) {
            "No video on this page yet. Play a video, then cast it — the Cast Framework module hooks in via CastEngine."
        } else {
            "Ready to cast: ${currentMediaUrl.take(90)}\n\n" +
                "Native Cast Framework session plugs in here (see android/README.md). " +
                "The web release casts today via the Chrome Cast SDK."
        }

    /** Last-resort handoff: open a detected stream with a capable handler. */
    fun openExternally(context: Context, url: String): Boolean {
        if (url.isBlank()) return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), "video/*")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try { context.startActivity(intent); true } catch (_: Exception) { false }
    }
}
