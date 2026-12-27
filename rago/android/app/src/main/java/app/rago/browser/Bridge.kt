package app.rago.browser

import android.webkit.JavascriptInterface
import org.json.JSONArray

/**
 * Callbacks from the page (JS bridge) into the owning activity.
 * Implemented by MainActivity; the bridge itself is a dumb pipe, exactly
 * like Soul's WebAppInterface (27 JS callbacks) minus the parts this app
 * doesn't need.
 */
interface BridgeHost {
    fun onSniffMedia(tabId: String, media: List<MediaItem>)
    fun onCapturePassword(host: String, user: String, pass: String)
    fun onToast(message: String)
}

/**
 * Exposed to pages as `window.rago` (Soul calls theirs "android").
 * Methods reachable from any loaded page — keep them narrow:
 * sniff results, password capture offers, GM xhr proxying, toasts.
 */
class RagoBridge(
    private val tabId: String,
    private val host: BridgeHost,
    private val onGmXhr: (id: String, url: String, method: String, headersJson: String, data: String) -> Unit
) {

    @JavascriptInterface
    fun sniffMedia(json: String) {
        val items = mutableListOf<MediaItem>()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url")
                if (url.isBlank()) continue
                items.add(MediaItem.of(url))
            }
        } catch (_: Exception) { }
        host.onSniffMedia(tabId, items)
    }

    @JavascriptInterface
    fun capturePassword(hostName: String, user: String, pass: String) {
        if (pass.isBlank()) return
        host.onCapturePassword(hostName, user, pass)
    }

    @JavascriptInterface
    fun gmXhr(id: String, url: String, method: String, headersJson: String, data: String) {
        onGmXhr(id, url, method, headersJson, data)
    }

    @JavascriptInterface
    fun toast(message: String) = host.onToast(message)
}
