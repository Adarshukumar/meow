package app.rago.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

/**
 * Per-tab WebView factory + clients — RAGO's equivalent of Soul's
 * WebNestView + LocalWebViewClient stack:
 *  - settings from prefs, with per-site overrides applied on navigation
 *  - adblock host interception for subresources (AdBlock)
 *  - magnet:/direct-media deep links routed to torrent/downloads
 *  - popups become real tabs (never system windows)
 *  - on finish: cosmetic cleaning, userscripts, sniff, autofill, capture
 */
class WebEngine(
    private val activity: Activity,
    private val db: RagoDb,
    private val host: Host
) {

    interface Host {
        fun onPageFinished(tabId: String, url: String, title: String)
        fun onProgress(tabId: String, progress: Int)
        fun onDownloadRequest(tabId: String, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?)
        fun onMagnetLink(magnet: String)
        /** Soul-style: popup windows open as a new in-app tab. */
        fun handlePopup(sourceTabId: String, transport: WebView.WebViewTransport, resultMsg: Message): Boolean
        fun onSniffMedia(tabId: String, media: List<MediaItem>)
        fun onCapturePassword(host: String, user: String, pass: String)
        fun onToast(message: String)
        fun onLongPress(tabId: String, webView: WebView, hitType: Int, extra: String?): Boolean
        /** HTML5 fullscreen video entered/exited (honors the fullscreenUI pref). */
        fun onFullscreenShow(customView: View)
        fun onFullscreenHide()
    }

    private val tabSecret = mutableMapOf<String, Boolean>()
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun createWebView(tabId: String, secret: Boolean): WebView {
        tabSecret[tabId] = secret
        val wv = WebView(activity)
        with(wv.settings) {
            javaScriptEnabled = RagoPrefs.jsDefault()
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = if (RagoPrefs.bool("mixedContentBlock", true))
                android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            else android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = !RagoPrefs.blockPopups()
            loadWithOverviewMode = true
            useWideViewPort = RagoPrefs.userAgent() == "desktop" || RagoPrefs.bool("fitToWidth")
            if (RagoPrefs.userAgent() == "desktop") userAgentString = DESKTOP_UA
            builtInZoomControls = true
            displayZoomControls = false
            cacheMode = if (RagoPrefs.bool("dataSaver")) android.webkit.WebSettings.LOAD_CACHE_ELSE_NETWORK
                else android.webkit.WebSettings.LOAD_DEFAULT
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, !RagoPrefs.bool("blockThirdPartyCookies", false))

        val bridge = RagoBridge(
            tabId = tabId,
            host = object : BridgeHost {
                override fun onSniffMedia(id: String, media: List<MediaItem>) = host.onSniffMedia(id, media)
                override fun onCapturePassword(h: String, u: String, p: String) = host.onCapturePassword(h, u, p)
                override fun onToast(m: String) = host.onToast(m)
            },
            onGmXhr = { id, url, method, headersJson, data ->
                ScriptEngine.handleGmXhr(wv, id, url, method, headersJson, data)
            }
        )
        wv.addJavascriptInterface(bridge, "rago")

        wv.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                when {
                    url.startsWith("magnet:") -> { host.onMagnetLink(url); return true }
                    isDirectMedia(url) && RagoPrefs.bool("downloadPromptSniff", true) && !request.isForMainFrame -> {
                        host.onDownloadRequest(tabId, url, wv.settings.userAgentString, null, null)
                        return true
                    }
                }
                return false
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                // Block ad subresources only; never the main frame (Soul parity).
                if (!request.isForMainFrame && AdBlock.shouldBlock(request.url.toString())) {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                applySiteSettings(view, url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                val isSecret = tabSecret[tabId] == true
                if (!isSecret) {
                    // Reader/translate need the DOM; sniff + scripts + cosmetic below.
                }
                if (RagoPrefs.adblockEnabled() && RagoPrefs.bool("adblockCosmetic", true)) {
                    view.evaluateJavascript(JsInject.COSMETIC_JS, null)
                }
                ScriptEngine.injectAll(db, view, url, isSecret)
                view.evaluateJavascript(JsInject.SNIFF_JS, null)
                if (RagoPrefs.bool("autofill", true) && !isSecret) {
                    val host = AdBlock.hostOf(url)
                    val pw = host?.let { db.passwordFor(it) }
                    if (pw != null) view.evaluateJavascript(JsInject.autofillJs(pw.user, pw.pass), null)
                    if (RagoPrefs.bool("capturePasswords", true)) {
                        view.evaluateJavascript(JsInject.CAPTURE_JS, null)
                    }
                }
                host.onPageFinished(tabId, url, view.title ?: url)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (request.isForMainFrame) {
                    host.onToast("Couldn't load ${AdBlock.hostOf(request.url.toString()) ?: "page"}")
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = host.onProgress(tabId, newProgress)

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (RagoPrefs.blockPopups() && !isUserGesture) return false
                return host.handlePopup(tabId, resultMsg.obj as WebView.WebViewTransport, resultMsg)
            }

            override fun onReceivedIcon(wv: WebView, icon: android.graphics.Bitmap?) {
                // Favicon capture seam: MainActivity may cache per-tab icons here.
            }

            override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
                fullscreenCallback = callback
                host.onFullscreenShow(view)
            }

            override fun onHideCustomView() {
                fullscreenCallback?.onCustomViewHidden()
                fullscreenCallback = null
                host.onFullscreenHide()
            }
        }

        wv.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            host.onDownloadRequest(tabId, url, userAgent, contentDisposition, mimeType)
        })

        wv.setOnLongClickListener {
            val result = wv.hitTestResult
            host.onLongPress(tabId, wv, result.type, result.extra)
        }
        return wv
    }

    /** Per-site overrides (🔒 panel): JS on/off, UA, applied at navigation start. */
    private fun applySiteSettings(wv: WebView, url: String) {
        val host = AdBlock.hostOf(url) ?: return
        val site = RagoPrefs.siteFor(host)
        wv.settings.javaScriptEnabled = when {
            site.has("js") -> site.optBoolean("js", true)
            else -> RagoPrefs.jsDefault()
        }
        val ua = site.optString("ua", RagoPrefs.userAgent())
        wv.settings.userAgentString = if (ua == "desktop") DESKTOP_UA else null
        wv.settings.useWideViewPort = ua == "desktop" || RagoPrefs.bool("fitToWidth")
    }

    fun forgetTab(tabId: String) { tabSecret.remove(tabId) }

    fun isDirectMedia(url: String): Boolean {
        val path = Uri.parse(url).path?.lowercase() ?: return false
        return DIRECT_MEDIA_EXTS.any(path::endsWith)
    }

    companion object {
        const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val DIRECT_MEDIA_EXTS = listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v", ".mp3", ".m4a", ".ogg", ".wav", ".opus", ".aac")
    }
}
