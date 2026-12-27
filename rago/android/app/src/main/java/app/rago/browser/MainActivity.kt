package app.rago.browser

import android.Manifest
import android.app.AlertDialog
import android.print.PrintManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.print.PrintAttributes
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import android.widget.ImageView
import app.rago.browser.databinding.ActivityMainBinding
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * RAGO Browser — main activity (Soul's WebViewActivity role), reimplemented.
 * Owns: tab list (one WebView each), home surface, toolbar/bottom bar,
 * omnibox suggestions, site bar actions (reader/translate/listen/videos),
 * menus, find, print, save-page, site settings, lock gating, gestures.
 */
class MainActivity : AppCompatActivity(), WebEngine.Host, TabSession.Host {

    private lateinit var binding: ActivityMainBinding
    private val db: RagoDb by lazy { RagoDb.get(this) }
    private val engine: WebEngine by lazy { WebEngine(this, db, this) }
    private val tts: TtsEngine by lazy { TtsEngine(this) }

    private var homeController: HomeController? = null
    private var isHomeVisible = false
    private var unlocked = false
    private var updatingOmni = false
    private var speaking = false
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var fullscreenView: View? = null
    private var drawerListMode = false
    private var drawerOpen = false

    private val closedTabs = mutableListOf<Pair<String, Boolean>>() // url → secret
    private val io = Executors.newCachedThreadPool { r -> Thread(r, "rago-main-io").apply { isDaemon = true } }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val lockLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) unlocked = true
    }

    /* ── Lifecycle ──────────────────────────────────────────────── */

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        TabSession.host = this
        drawerListMode = RagoPrefs.bool("drawerList", false)

        applyToolbarPosition()
        applyBottomBarPrefs()
        wireToolbar()
        wireOmniSuggestions()
        wireGestures()

        val intentUrl = extractIntentUrl(intent)
        val startup = RagoPrefs.str("startup", "home")
        val restored = if (RagoPrefs.bool("restoreTabs", true) && startup != "home") restoreTabs() else false
        if (!restored) {
            createTab(secret = false)
            val first = TabSession.active()
            val homepage = RagoPrefs.str("homepage")
            when {
                intentUrl != null && first != null -> loadUrl(first, intentUrl)
                startup == "homepage" && homepage.isNotBlank() && first != null -> loadUrl(first, homepage)
                else -> showHome()
            }
        } else if (intentUrl != null) {
            val tab = TabSession.active() ?: run { createTab(secret = false); TabSession.active() }
            if (tab != null) loadUrl(tab, intentUrl)
        }
        if (TabSession.tabs.isEmpty()) { createTab(secret = false); showHome() }
        syncToolbar()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val url = extractIntentUrl(intent) ?: return
        val tab = TabSession.active() ?: run { createTab(secret = false); TabSession.active() }
        if (tab != null) loadUrl(tab, url)
    }

    override fun onResume() {
        super.onResume()
        applyBottomBarPrefs()
        applyHandMode()
        if (RagoPrefs.bool("keepAwake")) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // PIN gate (Settings → Security): lock on entry + after backgrounding if asked.
        if (RagoPrefs.bool("lockEnabled") && RagoPrefs.hasPin() && !unlocked) {
            lockLauncher.launch(Intent(this, LockActivity::class.java))
        }
        if (homeController != null && isHomeVisible) homeController?.refresh()
        applyNightFilter()
    }

    override fun onPause() {
        super.onPause()
        TabSession.active()?.let { captureThumb(it) }
        persistTabs()
        if (RagoPrefs.bool("lockOnLeave") && RagoPrefs.bool("lockEnabled")) unlocked = false
    }

    override fun onDestroy() {
        TabSession.tabs.forEach { try { it.webView.destroy() } catch (_: Exception) { } }
        tts.shutdown()
        TabSession.reset()
        super.onDestroy()
    }

    /* ── TabSession.Host ────────────────────────────────────────── */

    override fun activateTab(id: String) {
        val tab = TabSession.find(id) ?: return
        TabSession.active()?.let { if (it.id != id) captureThumb(it) }
        TabSession.activeId = id
        showBrowser()
        TabSession.tabs.forEach { it.webView.visibility = if (it.id == id) View.VISIBLE else View.GONE }
        syncToolbar()
    }

    override fun createTab(secret: Boolean, url: String) {
        val tabId = java.util.UUID.randomUUID().toString().take(8)
        lastCreatedTabId = tabId
        val wv = engine.createWebView(tabId = tabId, secret = secret)
        // Text zoom from prefs (same key as web textScale)
        wv.settings.textZoom = RagoPrefs.int("textScale", 100).coerceIn(50, 200)
        // Record passive touch coords for context-menu placement.
        wv.setOnTouchListener { _, ev ->
            if (ev.action == MotionEvent.ACTION_DOWN) { lastTouchX = ev.x; lastTouchY = ev.y }
            false
        }
        val tab = TabState(id = lastCreatedTabId, secret = secret, webView = wv)
        TabSession.tabs.add(tab)
        binding.frameContainer.addView(
            wv,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        TabSession.activeId = tab.id
        showBrowser()
        TabSession.tabs.forEach { it.webView.visibility = if (it === tab) View.VISIBLE else View.GONE }
        if (url.isNotBlank()) loadUrl(tab, url)
        syncToolbar()
    }

    override fun closeTabById(id: String) {
        val tab = TabSession.find(id) ?: return
        if (tab.url.isNotBlank()) closedTabs.add(tab.url to tab.secret)
        binding.frameContainer.removeView(tab.webView)
        try { tab.webView.destroy() } catch (_: Exception) { }
        engine.forgetTab(id)
        val idx = TabSession.tabs.indexOf(tab)
        TabSession.tabs.remove(tab)
        if (TabSession.tabs.isEmpty()) {
            createTab(secret = false)
            showHome()
        } else if (TabSession.activeId == id) {
            val next = TabSession.tabs.getOrElse(idx.coerceAtMost(TabSession.tabs.size - 1)) { TabSession.tabs.last() }
            activateTab(next.id)
        }
        syncToolbar()
        persistTabs()
    }

    override fun closeAllTabs() {
        if (RagoPrefs.bool("confirmCloseTabs") && TabSession.tabs.size > 1) {
            AlertDialog.Builder(this)
                .setTitle("Close all tabs?")
                .setPositiveButton("Close all") { _, _ -> closeAllTabsNow() }
                .setNegativeButton("Cancel", null)
                .show()
        } else closeAllTabsNow()
    }

    private fun closeAllTabsNow() {
        val ids = TabSession.tabs.map { it.id }
        ids.forEach { id ->
            val tab = TabSession.find(id) ?: return@forEach
            binding.frameContainer.removeView(tab.webView)
            try { tab.webView.destroy() } catch (_: Exception) { }
            engine.forgetTab(id)
        }
        TabSession.tabs.clear()
        TabSession.activeId = null
        createTab(secret = false)
        showHome()
        persistTabs()
    }

    /* ── Browser/home switching ─────────────────────────────────── */

    private fun showBrowser() {
        isHomeVisible = false
        binding.homeContainer.visibility = View.GONE
        binding.frameContainer.visibility = View.VISIBLE
    }

    private fun showHome() {
        TabSession.active()?.let { captureThumb(it) }
        TabSession.tabs.forEach { it.webView.visibility = View.GONE }
        binding.frameContainer.visibility = View.GONE
        if (homeController == null) {
            homeController = HomeController(this, db, object : HomeController.Callbacks {
                override fun openUrl(url: String, newTab: Boolean) = openFromUi(url, newTab)
                override fun toast(message: String) = onToast(message)
            })
            homeController?.attach(binding.homeContainer)
        } else {
            homeController?.refresh()
        }
        binding.homeContainer.visibility = View.VISIBLE
        isHomeVisible = true
        syncToolbar()
    }

    private fun loadUrl(tab: TabState, raw: String) {
        val url = RagoLinks.normalize(raw)
        if (url.isBlank()) return
        if (url.startsWith("magnet:")) { openTorrent(url); return }
        tab.url = url
        showBrowser()
        tab.webView.visibility = View.VISIBLE
        tab.webView.loadUrl(url)
        syncToolbar()
    }

    private fun openFromUi(raw: String, newTab: Boolean) {
        val url = RagoLinks.normalize(raw)
        if (url.isBlank()) return
        if (url.startsWith("magnet:")) { openTorrent(url); return }
        if (newTab || TabSession.active() == null) createTab(secret = false, url = url)
        else loadUrl(TabSession.active()!!, url)
    }

    /* ── WebEngine.Host ─────────────────────────────────────────── */

    override fun onPageFinished(tabId: String, url: String, title: String) {
        val tab = TabSession.find(tabId) ?: return
        tab.url = url
        if (title.isNotBlank()) tab.title = title
        if (!tab.secret) db.recordHistory(url, tab.title)
        if (RagoPrefs.bool("safeBrowsing", true) && BAD_HOST_WORDS.any { tab.host.contains(it) }) {
            onToast("⚠ RAGO Safe Browsing: this host matches known-bad patterns")
        }
        if (tab.id == TabSession.activeId && !isHomeVisible) syncToolbar()
        if (tab.id == TabSession.activeId) applyNightFilter()
    }

    override fun onProgress(tabId: String, progress: Int) {
        if (tabId != TabSession.activeId) return
        binding.loadBar.progress = progress
        binding.loadBar.visibility = if (progress in 1..99) View.VISIBLE else View.GONE
    }

    override fun onDownloadRequest(tabId: String, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (url.startsWith("magnet:")) { openTorrent(url); return }
        DownloadEngine.enqueue(this, db, url, userAgent = userAgent, contentDisposition = contentDisposition, mimeType = mimeType)
    }

    override fun onMagnetLink(magnet: String) = openTorrent(magnet)

    override fun handlePopup(sourceTabId: String, transport: WebView.WebViewTransport, resultMsg: Message): Boolean {
        val source = TabSession.find(sourceTabId)
        createTab(secret = source?.secret == true)
        val tab = TabSession.active() ?: return false
        transport.webView = tab.webView
        resultMsg.sendToTarget()
        return true
    }

    override fun onSniffMedia(tabId: String, media: List<MediaItem>) {
        val tab = TabSession.find(tabId) ?: return
        val prevCount = tab.media.count { it.url !in media.map { m -> m.url } }
        tab.media.clear()
        tab.media.addAll(media.distinctBy { it.url })
        if (tab.id == TabSession.activeId) syncSiteBar(tab)
        val playable = tab.media.count { it.kind != MediaKind.IMAGE }
        if (playable > 0 && RagoPrefs.bool("downloadPromptSniff", true) && tab.lastSniffUrl != tab.url) {
            tab.lastSniffUrl = tab.url
            onToast("$playable media file(s) found — tap “Videos”")
        }
        if (prevCount < 0) { /* unreachable, keeps the branch obvious */ }
    }

    override fun onCapturePassword(host: String, user: String, pass: String) {
        runOnUiThread {
            val existing = db.passwordFor(host)
            if (existing != null && existing.pass == pass && existing.user == user) return@runOnUiThread
            if (!RagoPrefs.bool("capturePasswords", true)) return@runOnUiThread
            AlertDialog.Builder(this)
                .setTitle("Save password?")
                .setMessage("$user @ $host")
                .setPositiveButton("Save") { _, _ ->
                    db.addPassword(host, user, pass)
                    onToast("Password saved for $host")
                }
                .setNegativeButton("Not now", null)
                .show()
        }
    }

    override fun onToast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    override fun onLongPress(tabId: String, webView: WebView, hitType: Int, extra: String?): Boolean {
        val tab = TabSession.find(tabId) ?: return false
        val url = extra?.takeIf { it.isNotBlank() } ?: return false
        val items = mutableListOf<Pair<String, () -> Unit>>()
        val isAnchor = hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
            hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        val isImage = hitType == WebView.HitTestResult.IMAGE_TYPE ||
            hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        if (isAnchor) {
            items.add("Open link in new tab" to { createTab(tab.secret, url) })
            items.add("Copy link" to { copyText(url, "Link copied") })
        }
        if (isImage) {
            items.add("Download image" to { DownloadEngine.enqueue(this, db, url) })
            items.add("Open image viewer" to {
                startActivity(Intent(this, ImageViewerActivity::class.java).putExtra(ImageViewerActivity.EXTRA_URL, url))
            })
        }
        if (items.isEmpty()) return false
        showAnchoredPopup(webView, items)
        return true
    }

    override fun onFullscreenShow(customView: View) {
        fullscreenView = customView
        (customView.parent as? ViewGroup)?.removeView(customView)
        binding.contentRoot.addView(
            customView,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        customView.bringToFront()
        if (RagoPrefs.bool("fullscreenUI", true)) {
            binding.toolbarRoot.visibility = View.GONE
            binding.bottomBar.visibility = View.GONE
        }
    }

    override fun onFullscreenHide() {
        fullscreenView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        fullscreenView = null
        binding.toolbarRoot.visibility = View.VISIBLE
        applyBottomBarPrefs()
    }

    /* ── Toolbar ────────────────────────────────────────────────── */

    private fun wireToolbar() {
        binding.backButton.setOnClickListener { TabSession.active()?.webView?.goBack() }
        binding.forwardButton.setOnClickListener { TabSession.active()?.webView?.goForward() }
        binding.reloadButton.setOnClickListener { TabSession.active()?.webView?.reload() }
        binding.omni.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                val q = binding.omni.text.toString().trim()
                if (q.isNotEmpty()) {
                    binding.omni.dismissDropDown()
                    openFromUi(q, false)
                }
                true
            } else false
        }
        binding.omniGo.setOnClickListener {
            val q = binding.omni.text.toString().trim()
            if (q.isNotEmpty()) openFromUi(q, false)
        }
        binding.lockIcon.setOnClickListener {
            val tab = TabSession.active()
            if (tab != null && tab.host.isNotEmpty()) showSiteSettings(tab)
            else onToast("Open a page first")
        }
        binding.starButton.setOnClickListener { toggleBookmark() }
        binding.castButton.setOnClickListener { showCastDialog() }
        binding.tabsButton.setOnClickListener { openTabsDrawer() }
        binding.tabsButton.setOnLongClickListener {
            startActivity(Intent(this, TabSwitcherActivity::class.java)); true
        }
        binding.menuButton.setOnClickListener { showBrowserMenu(it) }
        // Bottom bar slots are bound by the action catalogue (applyBottomBarPrefs).
        wireBottomBarSwipe()
        wireDrawer()

        binding.readerChip.setOnClickListener { openReader() }
        binding.translateChip.setOnClickListener { showTranslateDialog() }
        binding.ttsChip.setOnClickListener { toggleListen() }
        binding.sniffChip.setOnClickListener { showMediaSheet() }
    }

    private fun syncToolbar() {
        val tab = TabSession.active()
        binding.tabsButton.text = TabSession.tabs.size.toString()
        updatingOmni = true
        binding.omni.setText(if (isHomeVisible) "" else (tab?.url ?: ""))
        updatingOmni = false
        binding.starButton.isSelected = tab != null && db.isBookmarked(tab.url)
        binding.secretBanner.visibility = if (tab?.secret == true) View.VISIBLE else View.GONE
        if (tab != null) syncSiteBar(tab)
    }

    private fun syncSiteBar(tab: TabState) {
        val showBar = tab.url.isNotBlank() && !isHomeVisible
        binding.siteBar.visibility = if (showBar) View.VISIBLE else View.GONE
        if (!showBar) return
        binding.siteHost.text = tab.host
        binding.lockIcon.text = if (tab.url.startsWith("https://")) "🔒" else "⚠"
        val site = RagoPrefs.siteFor(tab.host)
        val badge = binding.adblockBadge
        when {
            tab.secret -> { badge.text = "🕶 SECRET"; badge.setBackgroundColor(0xFFF59E0B.toInt()) }
            site.optBoolean("adblock", RagoPrefs.adblockEnabled()) && RagoPrefs.adblockEnabled() -> {
                badge.text = "ADBLOCK ON"; badge.setBackgroundColor(0xFF7C5CFF.toInt())
            }
            else -> { badge.text = "ADBLOCK OFF"; badge.setBackgroundColor(0xFF26334D.toInt()) }
        }
        val playable = tab.media.count { it.kind != MediaKind.IMAGE }
        binding.sniffChip.text = "Videos $playable"
        binding.readerChip.setTextColor(0xFFEEF2FF.toInt())
    }

    private fun toggleBookmark() {
        val tab = TabSession.active() ?: return
        if (tab.url.isBlank()) { onToast("Open a page first"); return }
        if (db.deleteBookmark(tab.url)) onToast("Bookmark removed")
        else { db.addBookmark(tab.title.ifBlank { tab.host }, tab.url); onToast("Bookmarked") }
        binding.starButton.isSelected = db.isBookmarked(tab.url)
        homeController?.refresh()
    }

    /* ── Omnibox suggestions ────────────────────────────────────── */

    private var suggestionUrls = listOf<String>()
    private var suggestToken = 0

    private fun wireOmniSuggestions() {
        binding.omni.threshold = 1
        binding.omni.setOnItemClickListener { _, _, position, _ ->
            val url = suggestionUrls.getOrNull(position)
            if (!url.isNullOrBlank()) openFromUi(url, true)
        }
        binding.omni.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (updatingOmni) return
                val q = s?.toString()?.trim().orEmpty()
                if (q.length < 2 || !RagoPrefs.bool("suggestions", true)) return
                val token = ++suggestToken
                mainHandler.postDelayed({
                    if (token == suggestToken) refreshSuggestions(q)
                }, 220)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
        })
    }

    private fun refreshSuggestions(q: String) {
        val displays = mutableListOf<String>()
        val urls = mutableListOf<String>()
        if (RagoLinks.looksLikeUrl(q)) {
            displays.add(q); urls.add(RagoLinks.normalize(q))
        }
        db.history(q.lowercase(), 3).forEach { h ->
            val label = h.title.ifBlank { h.url }
            if (label !in displays) { displays.add(label); urls.add(h.url) }
        }
        db.bookmarks(q.lowercase()).take(2).forEach { bm ->
            if (bm.url !in urls) { displays.add(bm.name.ifBlank { bm.url }); urls.add(bm.url) }
        }
        suggestionUrls = urls
        binding.omni.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, displays))
        if (displays.isNotEmpty()) binding.omni.showDropDown()
        // Live web suggestions (DuckDuckGo autocomplete) on a background thread.
        io.execute {
            try {
                val url = "https://duckduckgo.com/ac/?q=${Uri.encode(q)}&type=list"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000; readTimeout = 8000
                    setRequestProperty("User-Agent", "RAGO-Android")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                val arr = JSONArray(body)
                val list = arr.optJSONArray(1) ?: return@execute
                val extraD = mutableListOf<String>(); val extraU = mutableListOf<String>()
                for (i in 0 until minOf(5, list.length())) {
                    val t = list.optString(i)
                    if (t.isNotBlank()) { extraD.add(t); extraU.add(RagoLinks.searchUrl(t)) }
                }
                mainHandler.post {
                    if (binding.omni.text.toString().trim() == q) {
                        val mergedD = displays + extraD
                        suggestionUrls = urls + extraU
                        binding.omni.setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, mergedD))
                        if (mergedD.isNotEmpty()) binding.omni.showDropDown()
                    }
                }
            } catch (_: Exception) { }
        }
    }

    /* ── Browser menu (⋮) ───────────────────────────────────────── */

    private val MENU_LISTEN = 2001
    private val MENU_SAVE = 2002
    private val MENU_PRINT = 2003
    private val MENU_FIND = 2004
    private val MENU_CAST = 2005
    private val MENU_REOPEN = 2006

    private fun showBrowserMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.browser_menu, popup.menu)
        popup.menu.add(Menu.NONE, MENU_LISTEN, Menu.NONE, "Listen to page")
        popup.menu.add(Menu.NONE, MENU_SAVE, Menu.NONE, "Save page (HTML)")
        popup.menu.add(Menu.NONE, MENU_PRINT, Menu.NONE, "Print page")
        popup.menu.add(Menu.NONE, MENU_FIND, Menu.NONE, "Find on page")
        popup.menu.add(Menu.NONE, MENU_CAST, Menu.NONE, "Cast media")
        if (closedTabs.isNotEmpty()) popup.menu.add(Menu.NONE, MENU_REOPEN, Menu.NONE, "Reopen closed tab")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.m_new_tab -> createTab(secret = false)
                R.id.m_secret_tab -> if (RagoPrefs.bool("secretTabs", true)) createTab(secret = true)
                    else onToast("Secret tabs are off (Settings → Tabs)")
                R.id.m_bookmarks -> startActivity(Intent(this, BookmarksActivity::class.java))
                R.id.m_history -> startActivity(Intent(this, HistoryActivity::class.java))
                R.id.m_downloads -> startActivity(Intent(this, DownloadsActivity::class.java))
                R.id.m_torrent -> openTorrent("")
                R.id.m_scripts -> startActivity(Intent(this, ScriptsActivity::class.java))
                R.id.m_scan -> startActivity(Intent(this, ScanActivity::class.java))
                R.id.m_reader -> openReader()
                R.id.m_translate -> showTranslateDialog()
                R.id.m_settings -> startActivity(Intent(this, SettingsActivity::class.java))
                R.id.m_lock -> lockNow()
                MENU_LISTEN -> toggleListen()
                MENU_SAVE -> savePageHtml()
                MENU_PRINT -> printPage()
                MENU_FIND -> showFindDialog()
                MENU_CAST -> showCastDialog()
                MENU_REOPEN -> {
                    val (url, secret) = closedTabs.removeAt(closedTabs.lastIndex)
                    createTab(secret = secret, url = url)
                }
            }
            true
        }
        popup.show()
    }

    /* ── Site bar actions ───────────────────────────────────────── */

    private fun openReader() {
        val tab = TabSession.active() ?: return
        if (isHomeVisible || tab.url.isBlank()) { onToast("Open a page first"); return }
        tab.webView.evaluateJavascript(JsInject.READER_JS) { raw ->
            try {
                val decoded = JSONTokener(raw ?: "{}").nextValue() as? String ?: "{}"
                val obj = JSONObject(decoded)
                val text = obj.optString("text")
                if (text.length < 200) { onToast("Reader could not find article text on this page"); return@evaluateJavascript }
                ReaderHolder.title = obj.optString("title").ifBlank { tab.title }
                ReaderHolder.html = obj.optString("html")
                ReaderHolder.text = text
                startActivity(Intent(this, ReaderActivity::class.java))
            } catch (_: Exception) {
                onToast("Reader could not read this page")
            }
        }
    }

    private fun showTranslateDialog() {
        val tab = TabSession.active()
        val input = EditText(this).apply { hint = "Text to translate (or translate the whole page below)" }
        val targets = listOf("en", "ko", "ja", "zh-CN", "hi", "es", "fr", "de", "ar")
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, targets)
            setSelection(targets.indexOf(RagoPrefs.str("translateTarget", "en")).coerceAtLeast(0))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(input); addView(spinner)
        }
        AlertDialog.Builder(this)
            .setTitle("Translate")
            .setView(box)
            .setPositiveButton("Translate text") { _, _ ->
                val text = input.text.toString().trim()
                val to = spinner.selectedItem.toString()
                if (text.isEmpty()) return@setPositiveButton
                TranslateEngine.translateText(text, "auto", to) { result ->
                    if (result.isNullOrBlank()) onToast("Translate failed")
                    else AlertDialog.Builder(this).setTitle("Translation").setMessage(result)
                        .setPositiveButton("OK", null).show()
                }
            }
            .setNeutralButton("Translate page") { _, _ ->
                val wv = tab?.webView ?: return@setNeutralButton
                val to = spinner.selectedItem.toString()
                onToast("Translating page…")
                TranslateEngine.translatePage(wv, "auto", to) { n ->
                    onToast(if (n < 0) "Page translation needs a readable page" else "Translation done ($n blocks)")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toggleListen() {
        if (speaking) {
            tts.stop(); speaking = false
            binding.ttsChip.text = "Listen"
            onToast("Stopped")
            return
        }
        val tab = TabSession.active() ?: return
        tab.webView.evaluateJavascript("(document.body?document.body.innerText:'')") { raw ->
            try {
                val text = JSONTokener(raw ?: "\"\"").nextValue() as? String ?: ""
                if (text.isBlank()) { onToast("Nothing to read on this page"); return@evaluateJavascript }
                tts.speak(text)
                speaking = true
                binding.ttsChip.text = "Stop"
                onToast("Reading aloud… tap Listen again to stop")
            } catch (_: Exception) { onToast("Listen failed") }
        }
    }

    private fun showMediaSheet() {
        val tab = TabSession.active() ?: return
        tab.webView.evaluateJavascript(JsInject.SNIFF_JS, null)
        val media = tab.media.toList()
        if (media.isEmpty()) {
            onToast("No media detected yet — press play on the page, then reopen Videos")
            return
        }
        val labels = media.map { m ->
            val icon = when (m.kind) { MediaKind.VIDEO -> "🎬"; MediaKind.AUDIO -> "🎵"; MediaKind.IMAGE -> "🖼" }
            "$icon ${m.name}"
        }.toTypedArray()
        val types = media.map { it.kind }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Media on this page (${tab.host})")
            .setItems(labels) { _, which ->
                val item = media[which]
                when (types[which]) {
                    MediaKind.IMAGE -> startActivity(
                        Intent(this, ImageViewerActivity::class.java).putExtra(ImageViewerActivity.EXTRA_URL, item.url))
                    else -> startActivity(
                        Intent(this, PlayerActivity::class.java)
                            .putExtra(PlayerActivity.EXTRA_URL, item.url)
                            .putExtra(PlayerActivity.EXTRA_TITLE, item.name))
                }
            }
            .setNeutralButton("Download all videos") { _, _ ->
                media.filter { it.kind == MediaKind.VIDEO }.forEach { DownloadEngine.enqueue(this, db, it.url, it.name) }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCastDialog() {
        val tab = TabSession.active()
        val mediaUrl = tab?.media?.firstOrNull { it.kind == MediaKind.VIDEO }?.url ?: tab?.url ?: ""
        AlertDialog.Builder(this)
            .setTitle("Cast")
            .setMessage(CastEngine.statusText(mediaUrl))
            .setPositiveButton("Connect to a device…") { _, _ ->
                if (!CastEngine.isEnabled()) onToast("Cast is off — enable it in Settings → Cast")
                else if (!CastEngine.openExternally(this, mediaUrl)) onToast("No app can open this media")
                else onToast("Opened with a media handler")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    /* ── Menu extras: save / print / find ───────────────────────── */

    private fun savePageHtml() {
        val tab = TabSession.active() ?: return
        tab.webView.evaluateJavascript("(document.documentElement?document.documentElement.outerHTML:'')") { raw ->
            try {
                val html = JSONTokener(raw ?: "\"\"").nextValue() as? String ?: ""
                if (html.isBlank()) { onToast("Nothing to save"); return@evaluateJavascript }
                io.execute {
                    val dir = getExternalFilesDir("Download") ?: filesDir
                    val file = java.io.File(dir, "${tab.host.ifBlank { "page" }}.html")
                    file.writeText(html)
                    mainHandler.post { onToast("Saved ${file.name} to app downloads") }
                }
            } catch (_: Exception) { onToast("Save failed") }
        }
    }

    private fun printPage() {
        val tab = TabSession.active() ?: return
        val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
        val jobName = tab.title.ifBlank { "RAGO Page" }
        pm.print(jobName, tab.webView.createPrintDocumentAdapter(jobName), PrintAttributes.Builder().build())
    }

    private var findDialog: AlertDialog? = null
    private fun showFindDialog() {
        val tab = TabSession.active() ?: return
        if (isHomeVisible) { onToast("Open a page first"); return }
        val input = EditText(this).apply { hint = "Find on page…" }
        val count = TextView(this).apply { textSize = 12f; setPadding(0, 8, 0, 0) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(input); addView(count)
        }
        tab.webView.setFindListener { activeMatchIndex, _, _ ->
            if (input.text.isNotBlank()) count.text = "Match ${activeMatchIndex + 1}"
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                if (q.isNotBlank()) tab.webView.findAllAsync(q) else tab.webView.clearMatches()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
        })
        findDialog = AlertDialog.Builder(this)
            .setTitle("Find on page")
            .setView(box)
            .setPositiveButton("Next") { _, _ -> tab.webView.findNext(true) }
            .setNeutralButton("Previous") { _, _ -> tab.webView.findNext(false) }
            .setNegativeButton("Close") { _, _ -> tab.webView.clearMatches(); tab.webView.setFindListener(null) }
            .setOnDismissListener { tab.webView.clearMatches(); tab.webView.setFindListener(null) }
            .show()
    }

    /* ── Site settings (🔒) ─────────────────────────────────────── */

    private fun showSiteSettings(tab: TabState) {
        val site = RagoPrefs.siteFor(tab.host)
        val jsSwitch = Switch(this).apply {
            text = "JavaScript"; isChecked = site.optBoolean("js", RagoPrefs.jsDefault())
        }
        val adSwitch = Switch(this).apply {
            text = "Adblock on this site"; isChecked = site.optBoolean("adblock", RagoPrefs.adblockEnabled())
        }
        val uaSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Mobile", "Desktop"))
            setSelection(if (site.optString("ua", RagoPrefs.userAgent()) == "desktop") 1 else 0)
        }
        val uaLabel = TextView(this).apply { text = "User agent"; setPadding(0, 24, 0, 8) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(TextView(this@MainActivity).apply { text = "Settings for ${tab.host} — applied on reload" })
            addView(jsSwitch); addView(adSwitch); addView(uaLabel); addView(uaSpinner)
        }
        AlertDialog.Builder(this)
            .setTitle("Site settings")
            .setView(box)
            .setPositiveButton("Save & reload") { _, _ ->
                RagoPrefs.setSite(tab.host, "js", jsSwitch.isChecked)
                RagoPrefs.setSite(tab.host, "adblock", adSwitch.isChecked)
                RagoPrefs.setSite(tab.host, "ua", if (uaSpinner.selectedItemPosition == 1) "desktop" else "mobile")
                onToast("Saved for ${tab.host}")
                tab.webView.reload()
                syncSiteBar(tab)
            }
            .setNeutralButton("Clear site settings") { _, _ ->
                RagoPrefs.clearSite(tab.host)
                onToast("Site settings cleared")
                tab.webView.reload()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /* ── Downloads / torrent / lock routing ─────────────────────── */

    private fun openTorrent(magnet: String) {
        if (!RagoPrefs.bool("torrentEnabled", true)) {
            onToast("Torrent is off — enable it in Settings → Torrent")
            return
        }
        startActivity(Intent(this, TorrentActivity::class.java).putExtra(TorrentActivity.EXTRA_MAGNET, magnet))
    }

    private fun lockNow() {
        if (!RagoPrefs.hasPin()) {
            onToast("Set a PIN first: Settings → Security")
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        unlocked = false
        lockLauncher.launch(Intent(this, LockActivity::class.java))
    }

    /* ── Display prefs ──────────────────────────────────────────── */

    private fun applyToolbarPosition() {
        if (!RagoPrefs.bool("toolbarBottom")) return
        val toolbar = binding.toolbarRoot
        val parent = toolbar.parent as? ViewGroup ?: return
        val bottomIndex = parent.indexOfChild(binding.bottomBar)
        if (bottomIndex > 0 && parent.indexOfChild(toolbar) < bottomIndex) {
            parent.removeView(toolbar)
            parent.addView(toolbar, bottomIndex - 1)
        }
    }

    private fun applyBottomBarPrefs() {
        val show = RagoPrefs.bool("showBottomBar", true)
        binding.bottomBar.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        val ids = bottomBarIds()
        val slots = listOf(binding.bottomHome, binding.bottomTabs, binding.bottomSearch, binding.bottomFiles, binding.bottomSettings)
        slots.forEachIndexed { index, btn ->
            val action = BottomBarCatalogue.byId(ids.getOrElse(index) { "home" })
            btn.text = "${action.icon} ${action.short}"
            btn.textSize = 10f
            btn.setOnClickListener { performBottomAction(action.id) }
            btn.setOnLongClickListener { performBottomAction(action.secondary); true }
        }
    }

    private fun bottomBarIds(): List<String> =
        (RagoPrefs.str("bottomBarButtons", BottomBarCatalogue.DEFAULT)
            .split(",").map { it.trim().lowercase() } + BottomBarCatalogue.DEFAULT.split(","))
            .distinct().take(5)

    /** Adaptive bottom-bar catalogue actions (Bare parity): tap = primary, long-press = secondary. */
    private fun performBottomAction(id: String) {
        when (id) {
            "home" -> showHome()
            "tabs" -> openTabsDrawer()
            "search" -> { showBrowser(); binding.omni.requestFocus(); binding.omni.selectAll() }
            "downloads" -> startActivity(Intent(this, DownloadsActivity::class.java))
            "settings" -> startActivity(Intent(this, SettingsActivity::class.java))
            "back" -> TabSession.active()?.webView?.goBack()
            "forward" -> TabSession.active()?.webView?.goForward()
            "reload" -> TabSession.active()?.webView?.reload()
            "newtab" -> createTab(secret = false)
            "secrettab" -> if (RagoPrefs.bool("secretTabs", true)) createTab(secret = true)
                else onToast("Secret tabs are off (Settings → Tabs)")
            "find" -> showFindDialog()
            "bookmarks" -> startActivity(Intent(this, BookmarksActivity::class.java))
            "history" -> startActivity(Intent(this, HistoryActivity::class.java))
            "scripts" -> startActivity(Intent(this, ScriptsActivity::class.java))
            "scan" -> startActivity(Intent(this, ScanActivity::class.java))
            "reader" -> openReader()
            "translate" -> showTranslateDialog()
            "listen" -> toggleListen()
            "videos" -> showMediaSheet()
            "torrent" -> openTorrent("")
            "lock" -> lockNow()
        }
    }

    /** Swipe along the bottom bar to switch tabs (Bare gesture parity). */
    private fun wireBottomBarSwipe() {
        var startX = 0f
        binding.bottomBar.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> startX = ev.x
                MotionEvent.ACTION_UP -> {
                    if (!RagoPrefs.bool("gestures", true) || !RagoPrefs.bool("swipeTabs", true)) return@setOnTouchListener false
                    val dx = ev.x - startX
                    if (kotlin.math.abs(dx) > 180 && TabSession.tabs.size >= 2) {
                        val tabs = TabSession.tabs
                        val i = tabs.indexOfFirst { it.id == TabSession.activeId }
                        val next = tabs.getOrNull((i + if (dx < 0) 1 else -1 + tabs.size) % tabs.size)
                        if (next != null) activateTab(next.id)
                    }
                }
            }
            false
        }
    }

    /* ── Tabs drawer (Bare vertical drawer parity) ──────────────── */

    private fun wireDrawer() {
        binding.drawerNewBtn.setOnClickListener { createTab(secret = false); closeTabsDrawer() }
        binding.drawerSecretBtn.setOnClickListener {
            if (RagoPrefs.bool("secretTabs", true)) { createTab(secret = true); closeTabsDrawer() }
            else onToast("Secret tabs are off (Settings → Tabs)")
        }
        binding.drawerCloseAllBtn.setOnClickListener { closeAllTabs(); closeTabsDrawer() }
        binding.drawerModeBtn.setOnClickListener {
            drawerListMode = !drawerListMode
            RagoPrefs.setBool("drawerList", drawerListMode)
            updateDrawerModeLabel()
            refreshDrawer()
        }
        binding.drawerScrim.setOnClickListener { closeTabsDrawer() }
        updateDrawerModeLabel()
    }

    private fun updateDrawerModeLabel() {
        binding.drawerModeBtn.text = if (drawerListMode) "☰ List" else "▦ Grid"
    }

    private fun openTabsDrawer() {
        refreshDrawer()
        if (drawerOpen) return
        drawerOpen = true
        val panel = binding.tabsDrawer
        val scrim = binding.drawerScrim
        panel.animate().cancel()
        scrim.animate().cancel()
        scrim.visibility = View.VISIBLE
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(220).start()
        val w = (300 * resources.displayMetrics.density).toInt().toFloat()
        panel.visibility = View.VISIBLE
        panel.translationX = -w
        panel.animate().translationX(0f).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun closeTabsDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        val panel = binding.tabsDrawer
        val w = (300 * resources.displayMetrics.density).toInt().toFloat()
        panel.animate().translationX(-w).setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction { panel.visibility = View.GONE }
            .start()
        binding.drawerScrim.animate().alpha(0f).setDuration(200)
            .withEndAction { binding.drawerScrim.visibility = View.GONE }
            .start()
    }

    private fun refreshDrawer() {
        val items = TabSession.snapshot().sortedByDescending { it.pinned }
        val secretCount = items.count { it.secret }
        binding.drawerMeta.text = "${items.size} tab(s)" + if (secretCount > 0) " · $secretCount secret (🕶)" else ""
        binding.drawerList.layoutManager = LinearLayoutManager(this)
        binding.drawerList.adapter = DrawerAdapter(items)
    }

    private inner class DrawerHolder(
        val root: LinearLayout, val thumb: ImageView, val title: TextView, val host: TextView, val close: TextView
    ) : RecyclerView.ViewHolder(root)

    private inner class DrawerAdapter(private val items: List<TabInfo>) : RecyclerView.Adapter<DrawerHolder>() {
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DrawerHolder {
            val root = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(0xFF121A2C.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(8, 4, 8, 4) }
            }
            val thumb = ImageView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(84), dp(56))
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = getDrawable(R.drawable.chip_bg)
            }
            val texts = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) }
            }
            val title = TextView(this@MainActivity).apply {
                textSize = 14f; setTextColor(0xFFEEF2FF.toInt()); maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val host = TextView(this@MainActivity).apply {
                textSize = 11f; setTextColor(0xFF9AA7C2.toInt()); maxLines = 1
            }
            texts.addView(title); texts.addView(host)
            val close = TextView(this@MainActivity).apply {
                text = "✕"; textSize = 14f; setTextColor(0xFF9AA7C2.toInt())
                setPadding(dp(10), dp(10), dp(10), dp(10)); gravity = Gravity.CENTER
            }
            root.addView(thumb); root.addView(texts); root.addView(close)
            return DrawerHolder(root, thumb, title, host, close)
        }
        override fun onBindViewHolder(holder: DrawerHolder, position: Int) {
            val tab = items[position]
            val active = tab.id == TabSession.activeId
            holder.title.text = (if (tab.pinned) "📌 " else "") + (if (tab.secret) "🕶 " else "") +
                tab.title.ifBlank { "New tab" }
            holder.title.setTypeface(
                holder.title.typeface,
                if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
            holder.host.text = tab.host.ifBlank { "Home" }
            holder.thumb.visibility = if (drawerListMode) View.GONE else View.VISIBLE
            if (tab.thumb != null) holder.thumb.setImageBitmap(tab.thumb) else holder.thumb.setImageDrawable(null)
            holder.root.setOnClickListener { activateTab(tab.id); closeTabsDrawer() }
            holder.root.setOnLongClickListener { anchor ->
                val live = TabSession.find(tab.id) ?: return@setOnLongClickListener true
                val popup = PopupMenu(this@MainActivity, anchor)
                popup.menu.add(if (live.pinned) "Unpin tab" else "Pin tab")
                    .setOnMenuItemClickListener { live.pinned = !live.pinned; refreshDrawer(); true }
                popup.menu.add("Close tab")
                    .setOnMenuItemClickListener { closeTabById(tab.id); refreshDrawer(); true }
                popup.show()
                true
            }
            holder.close.setOnClickListener { closeTabById(tab.id); refreshDrawer() }
        }
    }

    private fun applyHandMode() {
        val pad = if (RagoPrefs.bool("handMode")) dp(56) else 0
        binding.shellRoot.setPadding(pad, 0, pad, 0)
    }

    private fun applyNightFilter() {
        val active = nightActive()
        val intensity = RagoPrefs.int("nightIntensity", 90)
        val tab = TabSession.active() ?: return
        val filter = if (active) "invert(1) hue-rotate(180deg) brightness(${intensity}%)" else ""
        tab.webView.evaluateJavascript(
            "(function(){var h=document.documentElement;if(h)h.style.filter='$filter';})()", null
        )
    }

    private fun nightActive(): Boolean {
        val scheduled = RagoPrefs.bool("nightMode")
        if (!scheduled) return false
        fun mins(v: String, def: Int): Int {
            val p = v.split(":")
            val h = p.getOrNull(0)?.toIntOrNull() ?: return def
            val m = p.getOrNull(1)?.toIntOrNull() ?: 0
            return h * 60 + m
        }
        val now = java.util.Calendar.getInstance()
        val cur = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)
        val a = mins(RagoPrefs.str("nightStart", "20:00"), 20 * 60)
        val b = mins(RagoPrefs.str("nightEnd", "07:00"), 7 * 60)
        return if (a <= b) cur in a until b else cur >= a || cur < b
    }

    /* ── Gestures & keys ────────────────────────────────────────── */

    private fun wireGestures() {
        var startX = 0f
        binding.toolbarRoot.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> startX = ev.x
                MotionEvent.ACTION_UP -> {
                    if (!RagoPrefs.bool("gestures", true) || !RagoPrefs.bool("swipeTabs", true)) return@setOnTouchListener false
                    val dx = ev.x - startX
                    if (kotlin.math.abs(dx) > 180 && TabSession.tabs.size >= 2) {
                        val tabs = TabSession.tabs
                        val i = tabs.indexOfFirst { it.id == TabSession.activeId }
                        val next = tabs.getOrNull((i + if (dx < 0) 1 else -1 + tabs.size) % tabs.size)
                        if (next != null) { activateTab(next.id); onToast("Tab: ${next.title}") }
                    }
                }
            }
            false
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Volume-key scrolling (same caveat as web: some OEMs intercept first)
        if (RagoPrefs.bool("volumeScroll")) {
            val tab = TabSession.active()
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) { tab?.webView?.scrollBy(0, -350); return true }
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) { tab?.webView?.scrollBy(0, 350); return true }
        }
        if (event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_T -> {
                    if (event.isShiftPressed) {
                        val last = closedTabs.lastOrNull()
                        if (last != null) { closedTabs.removeAt(closedTabs.lastIndex); createTab(last.second, last.first) }
                    } else createTab(secret = false)
                    return true
                }
                KeyEvent.KEYCODE_W -> { TabSession.active()?.let { closeTabById(it.id) }; return true }
                KeyEvent.KEYCODE_L -> { binding.omni.requestFocus(); binding.omni.selectAll(); return true }
                KeyEvent.KEYCODE_R -> { TabSession.active()?.webView?.reload(); return true }
                KeyEvent.KEYCODE_F -> { showFindDialog(); return true }
            }
        }
        if (keyCode == KeyEvent.KEYCODE_MENU) { showBrowserMenu(binding.menuButton); return true }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (drawerOpen) { closeTabsDrawer(); return true }
            if (fullscreenView != null) { onFullscreenHide(); return true }
            val tab = TabSession.active()
            if (!isHomeVisible && tab != null && tab.webView.canGoBack()) { tab.webView.goBack(); return true }
            if (isHomeVisible && TabSession.tabs.isNotEmpty()) { activateTab(TabSession.tabs.last().id); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    /* ── Persistence ────────────────────────────────────────────── */

    private fun persistTabs() {
        if (!RagoPrefs.bool("restoreTabs", true)) return
        val arr = JSONArray()
        TabSession.tabs.filter { !it.secret && it.url.isNotBlank() }.forEach {
            arr.put(JSONObject().put("url", it.url).put("pinned", it.pinned))
        }
        RagoPrefs.setStr("tabs", arr.toString())
    }

    private fun restoreTabs(): Boolean {
        val raw = RagoPrefs.str("tabs")
        if (raw.isBlank()) return false
        return try {
            val arr = JSONArray(raw)
            if (arr.length() == 0) return false
            var firstId: String? = null
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val url = o.optString("url")
                if (url.isBlank()) continue
                createTab(secret = false, url = url)
                val created = TabSession.active()
                created?.pinned = o.optBoolean("pinned", false)
                if (firstId == null) firstId = created?.id
            }
            firstId?.let { activateTab(it) }
            TabSession.tabs.isNotEmpty()
        } catch (_: Exception) { false }
    }

    private fun captureThumb(tab: TabState) {
        try {
            val wv = tab.webView
            if (wv.width <= 0 || wv.height <= 0) return
            val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            wv.draw(canvas)
            val scale = 360f / bmp.width.coerceAtLeast(1)
            tab.thumb = if (scale < 1f) Bitmap.createScaledBitmap(bmp, 360, (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
        } catch (_: Exception) { }
    }

    /* ── Helpers ────────────────────────────────────────────────── */

    private var lastCreatedTabId: String = ""

    private fun extractIntentUrl(intent: Intent): String? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.dataString
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
        Intent.ACTION_WEB_SEARCH -> intent.getStringExtra("query")
        else -> null
    }

    private fun copyText(text: String, msg: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("rago", text))
        onToast(msg)
    }

    private fun showAnchoredPopup(anchor: View, items: List<Pair<String, () -> Unit>>) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.chip_bg)
            setPadding(28, 14, 28, 14)
        }
        val window = PopupWindow(box, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        items.forEach { (label, action) ->
            val tv = TextView(this).apply {
                text = label; textSize = 14f; setTextColor(0xFFEEF2FF.toInt())
                setPadding(16, 22, 16, 22)
                isClickable = true
                setOnClickListener { window.dismiss(); action() }
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
            box.addView(tv)
        }
        val params = android.view.WindowManager.LayoutParams().apply {
            width = 620; height = android.view.WindowManager.LayoutParams.WRAP_CONTENT
            gravity = Gravity.TOP or Gravity.START
            x = lastTouchX.toInt().coerceIn(8, resources.displayMetrics.widthPixels - 640)
            y = (lastTouchY + anchor.top).toInt().coerceIn(90, resources.displayMetrics.heightPixels - 500)
        }
        window.showAtLocation(anchor, Gravity.TOP or Gravity.START, params.x, params.y)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // TabState extension used by the sniff callback (survives reloads per host).
    private var TabState.lastSniffUrl: String
        get() = sniffUrlCache[id] ?: ""
        set(value) { sniffUrlCache[id] = value }

    companion object {
        private const val REQ_CAMERA_FOR_TTS = 0 // (reserved; TTS needs no permission)
        private val BAD_HOST_WORDS = listOf("malware", "phishing", "free-gift-card", "verify-your-account", "secure-paypal-login")

        @Volatile
        private var sniffUrlCache: MutableMap<String, String> = mutableMapOf()
    }
}
