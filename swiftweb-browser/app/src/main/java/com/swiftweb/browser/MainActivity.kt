package com.swiftweb.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.Toolbar
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.bottomappbar.BottomAppBar
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.swiftweb.browser.data.AdBlocker
import com.swiftweb.browser.data.AppDatabase
import com.swiftweb.browser.data.Bookmark
import com.swiftweb.browser.data.HistoryEntry
import com.swiftweb.browser.data.Prefs
import com.swiftweb.browser.ui.BookmarksActivity
import com.swiftweb.browser.ui.HistoryActivity
import com.swiftweb.browser.ui.SettingsActivity
import com.swiftweb.browser.util.Scripts
import com.swiftweb.browser.util.SearchEngine
import com.swiftweb.browser.util.UrlUtils
import com.swiftweb.browser.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URL = "com.swiftweb.browser.EXTRA_URL"
        private const val BRIDGE = "SwiftWebBridge"
    }

    private lateinit var prefs: Prefs
    private lateinit var db: AppDatabase
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var contentFrame: FrameLayout
    private lateinit var videoContainer: FrameLayout
    private lateinit var bottomBar: BottomAppBar
    private lateinit var gestures: GestureDetector

    /** Text-only tab list. Each tab owns its own WebView; only the current one is attached. */
    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null
    private var nextTabId = 1
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        result.contents?.let { openUrl(it) }
    }

    private val storagePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        toast(getString(if (granted) R.string.storage_granted else R.string.storage_denied))
    }

    /** One WebView per tab, plus the state the browser keeps for it. */
    private inner class Tab(val id: Int, val incognito: Boolean) {
        val webView: WebView = WebView(this@MainActivity)
        var title: String = ""
        var url: String = ""
        val scriptHandles = mutableListOf<ScriptHandler>()

        init {
            setupWebView(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = Prefs(this)
        db = AppDatabase.get(this)
        if (prefs.filterCache.isNotBlank()) AdBlocker.load(prefs.filterCache)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        urlBar = findViewById(R.id.urlBar)
        progress = findViewById(R.id.progressBar)
        contentFrame = findViewById(R.id.contentFrame)
        videoContainer = findViewById(R.id.videoContainer)
        bottomBar = findViewById(R.id.bottomBar)

        // Swipe left/right on the toolbar or bottom bar to switch tabs.
        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val start = e1 ?: return false
                val dx = e2.x - start.x
                if (abs(dx) > 120 && abs(vx) > 600 && abs(dx) > abs(e2.y - start.y)) {
                    switchRelative(if (dx < 0) 1 else -1)
                    return true
                }
                return false
            }
        })
        listOf<View>(toolbar, bottomBar).forEach { v ->
            v.setOnTouchListener { _, e -> gestures.onTouchEvent(e); false }
        }

        urlBar.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) urlBar.selectAll() }
        urlBar.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                openUrl(v.text.toString())
                hideKeyboard()
                urlBar.clearFocus()
                true
            } else {
                false
            }
        }
        findViewById<ImageButton>(R.id.searchEngineBtn).setOnClickListener { cycleSearchEngine() }
        findViewById<ImageButton>(R.id.menuBtn).setOnClickListener { showMainMenu(it) }

        bottomBar.inflateMenu(R.menu.bottom_menu)
        bottomBar.setOnMenuItemClickListener { item -> onBottomItem(item.itemId) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = current?.webView
                when {
                    customViewCallback != null -> hideCustomView()
                    wv != null && wv.canGoBack() -> wv.goBack()
                    else -> {
                        // Let the system finish the activity, then re-arm this callback.
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        val initial = intent?.dataString ?: intent?.getStringExtra(EXTRA_URL)
        newTab(initial)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val url = intent?.dataString ?: intent?.getStringExtra(EXTRA_URL) ?: return
        openUrl(url)
    }

    override fun onResume() {
        super.onResume()
        tabs.forEach { applyTabPrefs(it) }
        current?.webView?.onResume()
        updateChrome()
    }

    override fun onPause() {
        current?.webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        tabs.forEach { it.webView.destroy() }
        tabs.clear()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- tabs

    private fun newTab(url: String? = null, incognito: Boolean = false): Tab {
        val t = Tab(nextTabId++, incognito)
        tabs += t
        switchTo(t)
        t.webView.loadUrl(UrlUtils.toUrl(url ?: prefs.homepage, engine()))
        return t
    }

    private fun switchTo(t: Tab) {
        current?.let {
            contentFrame.removeView(it.webView)
            it.webView.onPause()
        }
        current = t
        contentFrame.addView(t.webView, 0, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        t.webView.onResume()
        updateChrome()
    }

    private fun closeTab(t: Tab) {
        val index = tabs.indexOf(t)
        tabs.remove(t)
        if (current == t) {
            contentFrame.removeView(t.webView)
            current = null
        }
        t.webView.stopLoading()
        t.webView.destroy()
        if (tabs.isEmpty()) {
            newTab()
        } else if (current == null) {
            switchTo(tabs[index.coerceIn(0, tabs.size - 1)])
        }
    }

    private fun switchRelative(delta: Int) {
        val cur = current ?: return
        if (tabs.size < 2) return
        val next = (tabs.indexOf(cur) + delta + tabs.size) % tabs.size
        switchTo(tabs[next])
    }

    private fun showTabs() {
        val labels = tabs.map { t ->
            val name = t.title.ifBlank { t.url }.ifBlank { getString(R.string.new_tab) }
            if (t.incognito) "[${getString(R.string.incognito)}] $name" else name
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("${getString(R.string.tabs)} (${tabs.size})")
            .setItems(labels) { _, i -> switchTo(tabs[i]) }
            .setPositiveButton(R.string.new_tab) { _, _ -> newTab() }
            .setNeutralButton(R.string.new_incognito_tab) { _, _ -> newTab(incognito = true) }
            .setNegativeButton(R.string.close_tab) { _, _ -> current?.let { closeTab(it) } }
            .show()
    }

    private fun updateChrome() {
        val t = current ?: return
        if (!urlBar.hasFocus()) urlBar.setText(t.url)
        bottomBar.menu.findItem(R.id.action_back)?.isEnabled = t.webView.canGoBack()
        bottomBar.menu.findItem(R.id.action_forward)?.isEnabled = t.webView.canGoForward()
        bottomBar.menu.findItem(R.id.action_tabs)?.title = "${getString(R.string.tabs)} (${tabs.size})"
    }

    // ----------------------------------------------------------- web setup

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(tab: Tab) {
        val wv = tab.webView
        with(wv.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = true
            allowFileAccess = false
            allowContentAccess = false
            // Incognito: do not reuse cached responses. See README for limits.
            cacheMode = if (tab.incognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        }
        wv.webViewClient = BrowserClient(tab)
        wv.webChromeClient = BrowserChrome(tab)
        wv.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            handleDownload(url, userAgent, contentDisposition, mimeType)
        })
        applyTabPrefs(tab)
    }

    /** Applies settings that can change at runtime to one tab. */
    private fun applyTabPrefs(tab: Tab) {
        val wv = tab.webView
        val s = wv.settings
        s.userAgentString = if (prefs.desktopMode) desktopUserAgent() else null
        s.textZoom = prefs.fontScale
        s.blockNetworkImage = prefs.noImages
        s.loadsImagesAutomatically = !prefs.noImages
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            WebSettingsCompat.setForceDark(
                s,
                if (prefs.nightMode) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
            )
        }
        tab.scriptHandles.forEach { it.remove() }
        tab.scriptHandles.clear()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            Scripts.documentStart(webrtcBlocked = !prefs.webrtc)?.let { js ->
                tab.scriptHandles += WebViewCompat.addDocumentStartJavaScript(wv, js, setOf("*"))
            }
        }
    }

    private fun applyAllTabs() {
        tabs.forEach { applyTabPrefs(it) }
    }

    /** A generic desktop user agent derived from the WebView default, with the mobile parts removed. */
    private fun desktopUserAgent(): String =
        WebSettings.getDefaultUserAgent(this)
            .replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)")
            .replace(" Mobile", "")

    private fun engine(): SearchEngine = SearchEngine.byKey(prefs.searchEngine)

    private fun openUrl(raw: String) {
        val t = current
        if (t == null) newTab(raw) else t.webView.loadUrl(UrlUtils.toUrl(raw, engine()))
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlBar.windowToken, 0)
    }

    // ------------------------------------------------------- web callbacks

    private inner class BrowserClient(private val tab: Tab) : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val uri = request?.url ?: return false
            return handleExternal(uri)
        }

        @Deprecated("Deprecated in Java")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
            val target = url ?: return false
            return handleExternal(Uri.parse(target))
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val req = request ?: return null
            if (req.isForMainFrame) return null
            val host = req.url?.host
            val blocked = (prefs.adblock && AdBlocker.isAdHost(host)) ||
                (prefs.trackerBlock && AdBlocker.isTrackerHost(host))
            return if (blocked) emptyResponse() else null
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            tab.url = url.orEmpty()
            if (tab == current) {
                progress.progress = 0
                progress.visibility = View.VISIBLE
                updateChrome()
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            val wv = view ?: return
            tab.url = url.orEmpty()
            tab.title = wv.title.orEmpty()

            val css = AdBlocker.cosmeticCss(Uri.parse(tab.url).host, prefs.hideRules, prefs.adblock)
            if (css.isNotEmpty()) wv.evaluateJavascript(Scripts.injectCss(css), null)
            if (prefs.nightMode && !WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
                wv.evaluateJavascript(Scripts.nightFallback(), null)
            }
            if (!tab.incognito && tab.url.startsWith("http")) recordHistory(tab.url, tab.title)

            if (tab == current) {
                progress.visibility = View.GONE
                updateChrome()
            }
        }

        private fun emptyResponse() =
            WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }

    private inner class BrowserChrome(private val tab: Tab) : WebChromeClient() {

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            if (tab == current) {
                progress.progress = newProgress
                progress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }
        }

        override fun onReceivedTitle(view: WebView?, title: String?) {
            tab.title = title.orEmpty()
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view == null) return
            customViewCallback?.onCustomViewHidden()
            videoContainer.addView(view)
            videoContainer.visibility = View.VISIBLE
            customViewCallback = callback
        }

        override fun onHideCustomView() {
            hideCustomView()
        }

        /** Camera, microphone and location prompts from pages are declined. */
        override fun onPermissionRequest(request: PermissionRequest?) {
            request?.deny()
        }

        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?
        ): Boolean {
            val msg = resultMsg ?: return false
            if (prefs.popupBlock && !isUserGesture) {
                toast(getString(R.string.popup_blocked))
                return false
            }
            val t = Tab(nextTabId++, tab.incognito)
            tabs += t
            switchTo(t)
            (msg.obj as WebView.WebViewTransport).webView = t.webView
            msg.sendToTarget()
            return true
        }
    }

    private fun hideCustomView() {
        videoContainer.removeAllViews()
        videoContainer.visibility = View.GONE
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
    }

    /** Opens non-web links (mail, phone, store, app intents) in the matching app. */
    private fun handleExternal(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "data" || scheme == "blob") {
            return false
        }
        return try {
            if (scheme == "intent") {
                startActivity(Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME))
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            }
            true
        } catch (e: Exception) {
            toast(getString(R.string.no_app_for_link))
            true
        }
    }

    private fun recordHistory(url: String, title: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            db.history().deleteUrl(url)
            db.history().insert(
                HistoryEntry(url = url, title = title.ifBlank { url }, visitedAt = System.currentTimeMillis())
            )
        }
    }

    // ----------------------------------------------------------- downloads

    private fun handleDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
        if (!mimeType.isNullOrBlank()) request.setMimeType(mimeType)
        (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
        toast(getString(R.string.downloading, fileName))
    }

    // ------------------------------------------------------ manual element hide

    private inner class PickBridge(private val wv: WebView) {
        @JavascriptInterface
        fun onPicked(host: String?, selector: String?) {
            runOnUiThread {
                wv.removeJavascriptInterface(BRIDGE)
                val pageHost = Uri.parse(wv.url.orEmpty()).host
                val sel = selector?.trim().orEmpty()
                if (host.isNullOrBlank() || host != pageHost || sel.isEmpty() || sel.length > 200) {
                    toast(getString(R.string.nothing_hidden))
                    return@runOnUiThread
                }
                prefs.addHideRule(host, sel)
                toast(getString(R.string.element_hidden))
                wv.reload()
            }
        }
    }

    private fun startHideElement() {
        val wv = current?.webView ?: return
        wv.addJavascriptInterface(PickBridge(wv), BRIDGE)
        wv.evaluateJavascript(Scripts.PICK_ELEMENT, null)
        toast(getString(R.string.tap_element))
    }

    // ----------------------------------------------------------- menus

    private fun onBottomItem(id: Int): Boolean {
        val wv = current?.webView
        when (id) {
            R.id.action_back -> wv?.let { if (it.canGoBack()) it.goBack() }
            R.id.action_forward -> wv?.let { if (it.canGoForward()) it.goForward() }
            R.id.action_home -> openUrl(prefs.homepage)
            R.id.action_tabs -> showTabs()
            R.id.action_reload -> wv?.reload()
        }
        return true
    }

    private fun showMainMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.main_menu, popup.menu)
        popup.menu.findItem(R.id.m_desktop).isChecked = prefs.desktopMode
        popup.menu.findItem(R.id.m_night).isChecked = prefs.nightMode
        popup.setOnMenuItemClickListener { onMenuItem(it.itemId) }
        popup.show()
    }

    private fun onMenuItem(id: Int): Boolean {
        when (id) {
            R.id.m_new_tab -> newTab()
            R.id.m_new_incognito -> newTab(incognito = true)
            R.id.m_bookmark -> addBookmark()
            R.id.m_bookmarks -> startActivity(Intent(this, BookmarksActivity::class.java))
            R.id.m_history -> startActivity(Intent(this, HistoryActivity::class.java))
            R.id.m_downloads -> startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
            R.id.m_find -> showFindDialog()
            R.id.m_translate -> translatePage()
            R.id.m_save -> savePage()
            R.id.m_hide -> startHideElement()
            R.id.m_desktop -> {
                prefs.desktopMode = !prefs.desktopMode
                applyAllTabs()
                current?.webView?.reload()
            }
            R.id.m_night -> {
                prefs.nightMode = !prefs.nightMode
                applyAllTabs()
                current?.webView?.reload()
            }
            R.id.m_qr -> scanLauncher.launch(
                ScanOptions().setPrompt(getString(R.string.scan_qr)).setBeepEnabled(false)
            )
            R.id.m_share -> share()
            R.id.m_clear -> clearData()
            R.id.m_settings -> startActivity(Intent(this, SettingsActivity::class.java))
            else -> return false
        }
        return true
    }

    private fun cycleSearchEngine() {
        val all = SearchEngine.values()
        val next = all[(all.indexOf(engine()) + 1) % all.size]
        prefs.searchEngine = next.key
        toast(getString(R.string.engine_set, next.label))
    }

    private fun addBookmark() {
        val t = current ?: return
        val url = t.url
        if (url.isBlank()) return
        val title = t.title.ifBlank { url }
        lifecycleScope.launch(Dispatchers.IO) {
            val exists = db.bookmarks().countFor(url) > 0
            if (!exists) db.bookmarks().insert(Bookmark(title = title, url = url))
            runOnUiThread { toast(getString(if (exists) R.string.bookmark_exists else R.string.bookmark_added)) }
        }
    }

    private fun showFindDialog() {
        val wv = current?.webView ?: return
        val input = EditText(this).apply {
            hint = getString(R.string.find_in_page)
            isSingleLine = true
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        input.setPadding(pad, pad, pad, pad)

        val dialog = AlertDialog.Builder(this)
            .setView(input)
            .setPositiveButton(R.string.find_next, null)
            .setNeutralButton(R.string.find_prev, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { wv.findNext(true) }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { wv.findNext(false) }
        }
        dialog.setOnDismissListener { wv.clearMatches() }
        input.doAfterTextChanged { wv.findAllAsync(it?.toString().orEmpty()) }
        dialog.show()
    }

    private fun translatePage() {
        val t = current ?: return
        if (t.url.isBlank()) return
        val lang = Locale.getDefault().language.ifBlank { "en" }
        t.webView.loadUrl("https://translate.google.com/translate?sl=auto&tl=$lang&u=${Uri.encode(t.url)}")
    }

    private fun savePage() {
        val t = current ?: return
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
        val base = t.title.ifBlank { "page" }.replace(Regex("[^A-Za-z0-9_-]+"), "_").take(40)
        val file = File(dir, "${base}_${System.currentTimeMillis()}.mht")
        t.webView.saveWebArchive(file.absolutePath, false, ValueCallback<String> { path ->
            toast(if (path != null) getString(R.string.saved_to, path) else getString(R.string.save_failed))
        })
    }

    private fun share() {
        val url = current?.url.orEmpty()
        if (url.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        startActivity(Intent.createChooser(send, getString(R.string.share)))
    }

    private fun clearData() {
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_data)
            .setMessage(R.string.clear_confirm)
            .setPositiveButton(R.string.ok) { _, _ ->
                tabs.forEach {
                    it.webView.clearCache(true)
                    it.webView.clearFormData()
                    it.webView.clearHistory()
                }
                WebStorage.getInstance().deleteAllData()
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                lifecycleScope.launch(Dispatchers.IO) { db.history().clear() }
                toast(getString(R.string.data_cleared))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
