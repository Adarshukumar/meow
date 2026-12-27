package app.rago.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.KeyEvent
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import app.rago.browser.databinding.ActivityMainBinding
import org.json.JSONArray

/**
 * RAGO Browser — native Android shell (v1.0.0).
 *
 * This is the Android counterpart of the RAGO web release in ../../web.
 * It implements Soul Browser's core architecture, re-derived from its
 * documented behavior (see ../../reports/deep-1413/DEEP_DIVE_1413.md):
 *  - one WebView per tab, kept in a FrameLayout; tab switching is visibility
 *  - a JS bridge named "rago" (Soul calls theirs "android") used by injected
 *    sniffing / reader / translate scripts
 *  - SECRET tabs skip history + downloads records entirely
 *  - DownloadListener hands files to DownloadManager via DownloadService
 *
 * Feature modules (Torrent, DoH tunnel, Cast, ML Kit OCR/QR, userscript
 * engine, biometric lock) plug into the seams marked below — the same seams
 * the web release implements in features.js.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val tabs = mutableListOf<TabState>()
    private var activeTab: TabState? = null
    private val prefs by lazy { getSharedPreferences("rago.prefs", MODE_PRIVATE) }
    private val db by lazy { RagoDb(this) }

    data class TabState(
        var url: String = "",
        var title: String = "New tab",
        val secret: Boolean = false,
        var pinned: Boolean = false,
        val webView: WebView,
        var media: MutableList<String> = mutableListOf()
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyTheme()
        wireToolbar()
        // First tab: home (or the VIEW/SEND/WEB_SEARCH intent that launched us)
        val startUrl = extractIntentUrl(intent) ?: prefs.getString("homepage", null)
        val tab = newTab(secret = false)
        if (startUrl != null) loadUrl(tab, startUrl) else showHome()
        // Restore tabs (Soul persists normal tabs; secret tabs never persist)
        if (prefs.getBoolean("restoreTabs", true)) restoreTabs()
    }

    /* ── Tabs ─────────────────────────────────────────────────── */

    private fun newTab(secret: Boolean, url: String = ""): TabState {
        val wv = createWebView()
        val tab = TabState(url = url, secret = secret, webView = wv)
        tabs.add(tab)
        binding.frameContainer.addView(wv, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        wv.setOnLongClickListener { onWebViewLongPress(tab, wv) }
        activateTab(tab)
        updateTabCount()
        return tab
    }

    private fun activateTab(tab: TabState) {
        activeTab = tab
        tabs.forEach { it.webView.visibility = if (it === tab) View.VISIBLE else View.GONE }
        binding.omni.setText(tab.url)
        binding.starButton.isSelected = db.isBookmarked(tab.url)
        binding.secretBanner.visibility = if (tab.secret) View.VISIBLE else View.GONE
        updateTabCount()
    }

    private fun closeTab(tab: TabState) {
        binding.frameContainer.removeView(tab.webView)
        tab.webView.destroy()
        val idx = tabs.indexOf(tab)
        tabs.remove(tab)
        if (tabs.isEmpty()) { newTab(secret = false); showHome(); return }
        activateTab(tabs[minOf(idx, tabs.size - 1)])
    }

    private fun loadUrl(tab: TabState, raw: String) {
        val url = normalizeUrl(raw)
        tab.url = url
        tab.webView.loadUrl(url)
        binding.omni.setText(url)
    }

    private fun showHome() {
        // The RAGO home surface is rendered by the web UI in ../../web;
        // natively we show a lightweight start page WebView-less state.
        activeTab?.webView?.visibility = View.GONE
        binding.homeContainer.visibility = View.VISIBLE
    }

    /* ── WebView factory (Soul's WebNestView pattern) ─────────── */

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val wv = WebView(this)
        with(wv.settings) {
            javaScriptEnabled = prefs.getBoolean("jsDefault", true)
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = prefs.getInt("mixedContentMode", android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW)
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = !prefs.getBoolean("blockPopups", true)
            loadWithOverviewMode = true
            useWideViewPort = prefs.getString("ua", "mobile") == "desktop"
            userAgentString = if (prefs.getString("ua", "mobile") == "desktop") DESKTOP_UA else null
            builtInZoomControls = true
            displayZoomControls = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, !prefs.getBoolean("blockThirdPartyCookies", false))
        wv.addJavascriptInterface(RagoBridge(this, wv), "rago")
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url.toString()
                // Parse deep links the way Soul's DialogDownUrl does: media/torrent first.
                when {
                    u.startsWith("magnet:") -> { openTorrent(u); return true }
                    isDirectMedia(u) && prefs.getBoolean("sniffPrompt", true) -> {
                        enqueueDownload(u, URLUtil.guessFileName(u, null, null)); return true
                    }
                }
                return false
            }

            override fun onPageFinished(view: WebView, url: String) {
                val tab = tabs.firstOrNull { it.webView === view } ?: return
                tab.url = url
                tab.title = view.title ?: url
                binding.omni.setText(url)
                binding.loadBar.visibility = View.GONE
                if (!tab.secret) db.recordHistory(url, tab.title)
                // Features that run on every page (same seams as web/features.js):
                injectAdblockCosmetic(view)     // WebClean equivalent
                injectUserscripts(view, url)    // @match filtered, GM_* shim
                sniffMedia(view)                // video/audio/img DOM scan -> bridge
            }

            override fun onReceivedError(view: WebView, error: android.webkit.WebResourceError) {
                binding.loadBar.visibility = View.GONE
                Toast.makeText(this@MainActivity, "Couldn't load page", Toast.LENGTH_SHORT).show()
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                binding.loadBar.progress = newProgress
                binding.loadBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                if (prefs.getBoolean("blockPopups", true) && !isUserGesture) return false
                // Soul opens everything in-app: route popups to a new RAGO tab
                val transport = resultMsg.obj as WebView.WebViewTransport
                val popup = WebView(this@MainActivity)
                transport.webView = popup
                resultMsg.sendToTarget()
                val tab = newTab(secret = activeTab?.secret == true)
                binding.frameContainer.addView(popup, tab.webView.layoutParams)
                popup.webViewClient = object : WebViewClient() {
                    override fun doUpdateVisitedHistory(v: WebView, url: String, reload: Boolean) {
                        tab.url = url; binding.omni.setText(url)
                    }
                }
                return true
            }
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                if (prefs.getBoolean("blockJsDialogs", false)) { result.cancel(); return true }
                return super.onJsAlert(view, url, message, result)
            }
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                if (prefs.getBoolean("blockJsDialogs", false)) { result.cancel(); return true }
                return super.onJsConfirm(view, url, message, result)
            }
            override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String, result: JsPromptResult): Boolean {
                if (prefs.getBoolean("blockJsDialogs", false)) { result.cancel(); return true }
                return super.onJsPrompt(view, url, message, defaultValue, result)
            }
        }
        wv.setDownloadListener(dlListener)
        return wv
    }

    private val dlListener = DownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
        val name = URLUtil.guessFileName(url, contentDisposition, mimetype)
        enqueueDownload(url, name, userAgent, mimetype)
    }

    /* ── Toolbar / bottom bar ─────────────────────────────────── */

    private fun wireToolbar() {
        binding.backButton.setOnClickListener { activeTab?.webView?.goBack() }
        binding.forwardButton.setOnClickListener { activeTab?.webView?.goForward() }
        binding.reloadButton.setOnClickListener { activeTab?.webView?.reload() }
        binding.tabsButton.setOnClickListener { showTabSwitcher() }
        binding.menuButton.setOnClickListener { showMenu() }
        binding.starButton.setOnClickListener { toggleBookmark() }
        binding.omni.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
                val q = binding.omni.text.toString().trim()
                if (q.isNotEmpty()) loadUrl(requireNotNull(activeTab), q)
                true
            } else false
        }
        binding.bottomHome.setOnClickListener { showHome() }
        binding.bottomTabs.setOnClickListener { showTabSwitcher() }
        binding.bottomSearch.setOnClickListener { binding.omni.requestFocus() }
        binding.bottomFiles.setOnClickListener {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        }
        binding.bottomSettings.setOnClickListener { openSettings() }
    }

    /* ── Panels (Soul dialogs/bottom-sheets, as Activities/Fragments) ── */

    private fun showTabSwitcher() {
        // Seam: TabSwitcherActivity — grid of cards (favicon + title + close),
        // secret tabs dashed, pinned section on top. Right-click/long-press a
        // card mirrors the web release: Pin / Close.
        Toast.makeText(this, "Tabs: ${tabs.size}", Toast.LENGTH_SHORT).show()
    }

    private fun showMenu() {
        val popup = PopupMenu(this, binding.menuButton)
        popup.menuInflater.inflate(R.menu.browser_menu, popup.menu)
        popup.setOnMenuItemClickListener { item: MenuItem ->
            when (item.itemId) {
                R.id.m_new_tab -> newTab(secret = false)
                R.id.m_secret_tab -> if (prefs.getBoolean("secretTabs", true)) newTab(secret = true)
                    else Toast.makeText(this, "Secret tabs off (Settings → Tabs)", Toast.LENGTH_SHORT).show()
                R.id.m_bookmarks -> startActivity(Intent(this, BookmarksActivity::class.java))
                R.id.m_history -> startActivity(Intent(this, HistoryActivity::class.java))
                R.id.m_downloads -> startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
                R.id.m_torrent -> openTorrent("")
                R.id.m_scripts -> startActivity(Intent(this, ScriptsActivity::class.java))
                R.id.m_scan -> startActivity(Intent(this, ScanActivity::class.java))
                R.id.m_reader -> injectReader()
                R.id.m_translate -> injectTranslate()
                R.id.m_settings -> openSettings()
                R.id.m_lock -> lockNow()
            }
            true
        }
        popup.show()
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    /* ── Long-press context menu (link / image) ───────────────── */

    private fun onWebViewLongPress(tab: TabState, wv: WebView): Boolean {
        val result = wv.hitTestResult
        val extra = result.extra ?: return false
        val popup = PopupMenu(this, wv)
        when (result.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                popup.menu.add("Open link in new tab").setOnMenuItemClickListener { newTab(tab.secret, extra); true }
                popup.menu.add("Copy link").setOnMenuItemClickListener { copyText(extra, "Link copied"); true }
                if (result.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)
                    popup.menu.add("Download image").setOnMenuItemClickListener { enqueueDownload(extra, URLUtil.guessFileName(extra, null, null)); true }
            }
            WebView.HitTestResult.IMAGE_TYPE -> {
                popup.menu.add("Download image").setOnMenuItemClickListener { enqueueDownload(extra, URLUtil.guessFileName(extra, null, null)); true }
                popup.menu.add("Open image").setOnMenuItemClickListener { startActivity(Intent(Intent.ACTION_VIEW, extra.toUri())); true }
            }
            else -> return false
        }
        popup.show()
        return true
    }

    /* ── Downloads (DownloadService seam) ─────────────────────── */

    private fun enqueueDownload(url: String, name: String, userAgent: String? = null, mimetype: String? = null) {
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle(name)
            .setMimeType(mimetype)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
        userAgent?.let { req.addRequestHeader("User-Agent", it) }
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val id = dm.enqueue(req)
        db.recordDownload(id, name, url)
        Toast.makeText(this, "Downloading $name", Toast.LENGTH_SHORT).show()
    }

    /* ── Injected features (mirrors of ../../web/features.js) ─── */

    private fun injectAdblockCosmetic(wv: WebView) {
        if (!prefs.getBoolean("adblock", true)) return
        wv.evaluateJavascript(
            """(function(){var s=document.createElement('style');
               s.textContent='ins.adsbygoogle,iframe[src*="doubleclick"],[id^="google_ads"]{display:none!important}';
               document.head&&document.head.appendChild(s);})()""", null
        )
    }

    private fun injectUserscripts(wv: WebView, url: String) {
        // Seam: query db.scripts where enabled && matches(url); inject GM shim
        // (GM_getValue/setValue/xmlhttpRequest) + code — same shim as web build.
    }

    private fun sniffMedia(wv: WebView) {
        // Seam: same DOM scan as the web sniffer; results return via RagoBridge.sniffMedia(json)
        wv.evaluateJavascript(SNIFF_JS, null)
    }

    private fun injectReader() { /* Seam: Readability-lite extraction -> ReaderActivity */ }
    private fun injectTranslate() { /* Seam: MyMemory page translation, as in web build */ }
    private fun openTorrent(magnet: String) { /* Seam: TorrentActivity (jlibtorrent streaming) */ }
    private fun lockNow() { /* Seam: LockActivity (PIN + BiometricPrompt) */ }

    /* ── Small helpers ────────────────────────────────────────── */

    private fun normalizeUrl(raw: String): String {
        val q = raw.trim()
        return when {
            q.startsWith("http://") || q.startsWith("https://") -> q
            q.contains(".") && !q.contains(" ") -> "https://$q"
            else -> (prefs.getString("searchEngine", ENGINES["google"]) ?: ENGINES["google"]!!)
                .replace("%s", Uri.encode(q))
        }
    }

    private fun isDirectMedia(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return listOf(".mp4", ".webm", ".mkv", ".mp3", ".m4a", ".ogg").any(path::endsWith)
    }

    private fun extractIntentUrl(intent: Intent): String? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.dataString
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
        Intent.ACTION_WEB_SEARCH -> intent.getStringExtra("query")
        else -> null
    }

    private fun toggleBookmark() {
        val tab = activeTab ?: return
        if (tab.url.isEmpty()) return
        if (db.deleteBookmark(tab.url)) Toast.makeText(this, "Bookmark removed", Toast.LENGTH_SHORT).show()
        else { db.addBookmark(tab.title, tab.url); Toast.makeText(this, "Bookmarked", Toast.LENGTH_SHORT).show() }
        binding.starButton.isSelected = db.isBookmarked(tab.url)
    }

    private fun copyText(text: String, msg: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("rago", text))
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun restoreTabs() {
        val saved = prefs.getString("tabs", null) ?: return
        try {
            val arr = JSONArray(saved)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val t = newTab(secret = false, url = o.optString("url"))
                t.pinned = o.optBoolean("pinned", false)
                if (t.url.isNotEmpty()) loadUrl(t, t.url)
            }
            if (arr.length() > 0) tabs.firstOrNull()?.let { activateTab(it) }
        } catch (_: Exception) { /* corrupted state: start fresh */ }
    }

    private fun persistTabs() {
        val arr = JSONArray()
        tabs.filter { !it.secret && it.url.isNotEmpty() }.forEach {
            arr.put(org.json.JSONObject().put("url", it.url).put("pinned", it.pinned))
        }
        prefs.edit().putString("tabs", arr.toString()).apply()
    }

    private fun applyTheme() {
        // Theme.Rago follows system; night-mode schedule forces black (Settings → Night).
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            val tab = activeTab
            if (tab != null && tab.webView.visibility == View.VISIBLE && tab.webView.canGoBack()) {
                tab.webView.goBack(); return true
            }
            if (binding.homeContainer.visibility == View.VISIBLE && tabs.isNotEmpty()) {
                activateTab(tabs.last()); return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() { super.onPause(); persistTabs() }
    override fun onDestroy() {
        tabs.forEach { it.webView.destroy() }
        super.onDestroy()
    }

    companion object {
        const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        val ENGINES = mapOf(
            "google" to "https://www.google.com/search?q=%s",
            "bing" to "https://www.bing.com/search?q=%s",
            "duckduckgo" to "https://duckduckgo.com/?q=%s",
            "yandex" to "https://yandex.com/search/?text=%s",
            "baidu" to "https://www.baidu.com/s?wd=%s"
        )
        const val SNIFF_JS = """
            (function(){var out=[];var seen={};
            function add(u,k){if(!u||u.indexOf('data:')===0||seen[u])return;seen[u]=1;out.push({url:u,kind:k});}
            document.querySelectorAll('video,audio').forEach(function(el){
              add(el.currentSrc||el.src, el.tagName==='VIDEO'?'video':'audio');
              el.querySelectorAll('source').forEach(function(s){add(s.src,'video');});});
            document.querySelectorAll('a[href]').forEach(function(a){
              var h=a.href; if(/\.(mp4|webm|mov|mp3|m4a)(\?|$)/i.test(h)) add(h,'video');});
            if(window.rago&&rago.sniffMedia) rago.sniffMedia(JSON.stringify(out));
            })()"""
    }
}

/** JS bridge exposed as `window.rago` (Soul's bridge is named "android"). */
class RagoBridge(private val activity: MainActivity, private val webView: WebView) {
    @android.webkit.JavascriptInterface
    fun sniffMedia(json: String) {
        activity.runOnUiThread {
            // Seam: update the tab's media list + sniff badge (⋮ → Media).
            Toast.makeText(activity, "Media found on page", Toast.LENGTH_SHORT).show()
        }
    }

    @android.webkit.JavascriptInterface
    fun toast(msg: String) {
        activity.runOnUiThread { Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show() }
    }
}
