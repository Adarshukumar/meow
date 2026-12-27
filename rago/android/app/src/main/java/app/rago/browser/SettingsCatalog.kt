package app.rago.browser

/**
 * Settings catalog — the Android twin of the web build's CATS table
 * (rago/web/features.js). Every row maps to a real RagoPrefs key with the
 * same default the engines read, so every switch/select/slider here does
 * something observable in the browser.
 */
object SettingsCatalog {

    enum class Kind { SWITCH, SELECT, TEXT, RANGE, PERCENT, ACTION }

    data class Row(
        val key: String = "",
        val title: String,
        val kind: Kind,
        val defBool: Boolean = false,
        val defStr: String = "",
        val defInt: Int = 0,
        val defFloat: Float = 1f,
        val options: List<Pair<String, String>> = emptyList(), // value → label
        val min: Int = 0,
        val max: Int = 100,
        val action: String = ""
    )

    data class Category(
        val id: String,
        val icon: String,
        val title: String,
        val desc: String,
        val rows: List<Row>
    )

    private fun sw(key: String, title: String, def: Boolean = false) =
        Row(key = key, title = title, kind = Kind.SWITCH, defBool = def)

    private fun sel(key: String, title: String, options: List<Pair<String, String>>, def: String) =
        Row(key = key, title = title, kind = Kind.SELECT, options = options, defStr = def)

    private fun txt(key: String, title: String, def: String = "") =
        Row(key = key, title = title, kind = Kind.TEXT, defStr = def)

    private fun rng(key: String, title: String, min: Int, max: Int, def: Int) =
        Row(key = key, title = title, kind = Kind.RANGE, min = min, max = max, defInt = def)

    private fun pct(key: String, title: String, min: Int, max: Int, def: Float) =
        Row(key = key, title = title, kind = Kind.PERCENT, min = min, max = max, defFloat = def)

    private fun act(id: String, title: String) =
        Row(title = title, kind = Kind.ACTION, action = id)

    val CATEGORIES: List<Category> = listOf(
        Category(
            "home", "🏠", "Startup & home",
            "What opens at launch, and what the home screen shows.",
            listOf(
                sel("startup", "On launch", listOf(
                    "home" to "Home screen", "homepage" to "Homepage", "restore" to "Restore last tabs"
                ), "home"),
                txt("homepage", "Homepage URL"),
                sw("restoreTabs", "Restore tabs on launch", true),
                sw("confirmCloseTabs", "Confirm before closing all tabs", true),
                sw("homeGreeting", "Greeting on home", true),
                sw("homeWidgets", "Bookmarks & search widgets", true),
                sw("quickAccess", "Quick-access grid", true),
                sw("newsEnabled", "News cards (RSS)", true),
                txt("newsFeed", "News feed URL", "https://feeds.bbci.com/news/world/rss.xml"),
                sw("pullRefresh", "Pull down on home to refresh", true)
            )
        ),
        Category(
            "ui", "🎨", "Interface",
            "Bars, layout and text size.",
            listOf(
                sw("toolbarBottom", "Toolbar at bottom", false),
                sw("showBottomBar", "Bottom bar", true),
                act("bottomBarCatalogue", "Bottom bar buttons — assign actions"),
                sw("handMode", "One-hand mode (side padding)", false),
                sw("keepAwake", "Keep screen on while browsing", false),
                sel("tabLayout", "Tab switcher layout", listOf("grid" to "Grid", "list" to "List"), "grid"),
                rng("textScale", "Text size %", 50, 200, 100)
            )
        ),
        Category(
            "search", "🔍", "Search",
            "Default engine and omnibox suggestions.",
            listOf(
                sel("engine", "Search engine", listOf(
                    "google" to "Google", "bing" to "Bing", "duckduckgo" to "DuckDuckGo",
                    "yandex" to "Yandex", "baidu" to "Baidu", "mojeek" to "Mojeek", "custom" to "Custom…"
                ), "google"),
                txt("customEngine", "Custom engine URL (use %s)", "https://duckduckgo.com/?q=%s"),
                sw("suggestions", "Omnibox suggestions", true)
            )
        ),
        Category(
            "tabs", "▦", "Tabs & gestures",
            "Secret tabs, swipe navigation and keys.",
            listOf(
                sw("secretTabs", "Secret tabs", true),
                sw("swipeTabs", "Swipe toolbar to switch tabs", true),
                sw("gestures", "Gestures enabled", true),
                sw("volumeScroll", "Volume keys scroll the page", false)
            )
        ),
        Category(
            "web", "🌐", "Web pages",
            "How pages load by default. Per-site overrides live behind the 🔒 in the address bar.",
            listOf(
                sw("jsDefault", "JavaScript by default", true),
                sw("blockPopups", "Block popups", true),
                sw("blockThirdPartyCookies", "Block third-party cookies", false),
                sw("mixedContentBlock", "Block mixed content", true),
                sw("dataSaver", "Data saver (cache-first loads)", false),
                sw("adblockCosmetic", "Hide ad placeholders (cosmetic filtering)", true),
                sw("autofill", "Autofill saved logins", true),
                sw("fitToWidth", "Fit pages to phone width (keep my user-agent)", false),
                act("siteHelp", "Per-site settings (🔒)")
            )
        ),
        Category(
            "adblock", "🛡", "Adblock",
            "Request blocking, custom hosts and filter subscriptions.",
            listOf(
                sw("adblock", "Adblock enabled", true),
                act("adhosts", "Custom blocked hosts"),
                act("adblockSubs", "Filter subscriptions"),
                act("adblockStats", "Blocked host count")
            )
        ),
        Category(
            "privacy", "🕶", "Privacy & data",
            "Erase browsing traces. Secret tabs never write history in the first place.",
            listOf(
                sw("safeBrowsing", "Safe Browsing warnings", true),
                sw("scriptsInSecret", "Run userscripts in secret tabs", false),
                act("clearHistory", "Clear history"),
                act("clearCookies", "Clear cookies"),
                act("clearCache", "Clear cache"),
                act("clearAllData", "Clear all browsing data")
            )
        ),
        Category(
            "security", "🔐", "Security & lock",
            "PIN lock, biometrics and the password vault. Vault entries are stored locally — treat exports carefully.",
            listOf(
                sw("lockEnabled", "PIN lock", false),
                sw("lockOnLeave", "Lock when app backgrounds", false),
                sw("biometric", "Allow biometric unlock", true),
                sw("capturePasswords", "Ask to save passwords", true),
                act("setPin", "Set / change PIN"),
                act("lockNow", "Lock now"),
                act("openPasswords", "Password vault"),
                act("exportPasswords", "Export passwords (JSON)"),
                act("clearPasswords", "Delete all saved passwords")
            )
        ),
        Category(
            "downloads", "⬇", "Downloads",
            "Files land in public Downloads; RAGO keeps the library list.",
            listOf(
                sw("downloadPromptSniff", "Notify when media is found on a page", true),
                act("openDownloads", "Open Downloads"),
                act("clearDlRecords", "Clear download records")
            )
        ),
        Category(
            "torrent", "🧲", "Torrent",
            "Magnet streaming via libtorrent. Files stream into the app torrent folder.",
            listOf(
                sw("torrentEnabled", "Torrent streaming", true),
                act("torrentFolder", "Torrent save folder"),
                act("torOpen", "Open torrent page")
            )
        ),
        Category(
            "media", "🎬", "Media, player & cast",
            "Fullscreen behaviour and casting.",
            listOf(
                sw("castEnabled", "Cast", true),
                sw("fullscreenUI", "Hide UI in fullscreen video", true),
                act("castHelp", "Cast status")
            )
        ),
        Category(
            "scripts", "📜", "Userscripts",
            "Tampermonkey-style scripts with GM_* APIs. Runs at document-end unless @run-at says otherwise.",
            listOf(
                sw("scriptsEnabled", "Userscripts enabled", true),
                sw("gmApis", "GM_* APIs (cross-origin fetch proxy)", true),
                act("openScripts", "Manage scripts")
            )
        ),
        Category(
            "reader", "📖", "Reader & translate",
            "Clean-article view and page translation.",
            listOf(
                sel("translateTarget", "Translate target language", listOf(
                    "en" to "English", "ko" to "Korean", "ja" to "Japanese", "zh-CN" to "Chinese (Simplified)",
                    "hi" to "Hindi", "es" to "Spanish", "fr" to "French", "de" to "German", "ar" to "Arabic"
                ), "en"),
                act("readerHelp", "How Reader works")
            )
        ),
        Category(
            "tts", "🔊", "Text to speech",
            "Voice, rate and pitch for Listen, Reader and scan results.",
            listOf(
                act("pickVoice", "Voice"),
                pct("ttsRate", "Speech rate", 50, 200, 1f),
                pct("ttsPitch", "Pitch", 50, 150, 1f)
            )
        ),
        Category(
            "doh", "🌍", "DNS over HTTPS",
            "Encrypted resolver used by the built-in test queries (the OS resolver still handles normal WebView loads).",
            listOf(
                sel("dohPreset", "Resolver", listOf(
                    "cloudflare" to "Cloudflare 1.1.1.1", "google" to "Google 8.8.8.8",
                    "quad9" to "Quad9", "nextdns" to "NextDNS", "opendns" to "OpenDNS",
                    "adguard" to "AdGuard", "custom" to "Custom…"
                ), "cloudflare"),
                txt("dohCustom", "Custom resolver URL"),
                act("dohTest", "Test resolver")
            )
        ),
        Category(
            "night", "🌙", "Night mode",
            "Scheduled invert filter on web pages.",
            listOf(
                sw("nightMode", "Night schedule", false),
                txt("nightStart", "Start (HH:mm)", "20:00"),
                txt("nightEnd", "End (HH:mm)", "07:00"),
                rng("nightIntensity", "Intensity %", 50, 120, 90)
            )
        ),
        Category(
            "backup", "💾", "Backup & app",
            "One-file JSON backup — interchangeable with the web release. Google Drive needs your own OAuth client (see android/README.md).",
            listOf(
                act("backupExport", "Export backup (JSON file)"),
                act("backupImport", "Import backup"),
                act("resetSettings", "Reset all settings"),
                act("storageInfo", "Storage usage"),
                act("appInfo", "About RAGO"),
                act("appIcon", "App icon (Light / Dark / Retro)"),
                act("replayWelcome", "Replay welcome setup")
            )
        )
    )

    fun byId(id: String): Category = CATEGORIES.firstOrNull { it.id == id } ?: CATEGORIES.first()
}

/**
 * Adaptive bottom-bar action catalogue (Bare parity): each of the 5 slots
 * holds an action id (pref "bottomBarButtons", comma list); long-press runs
 * the secondary action. Settings → Interface offers the assignment UI.
 */
object BottomBarCatalogue {

    data class Action(val id: String, val label: String, val short: String, val icon: String, val secondary: String)

    val DEFAULT = "home,tabs,search,downloads,settings"

    val ACTIONS: List<Action> = listOf(
        Action("home", "Home", "Home", "⌂", "newtab"),
        Action("tabs", "Tabs drawer", "Tabs", "▦", "secrettab"),
        Action("search", "Search", "Search", "⌕", "find"),
        Action("downloads", "Files", "Files", "↓", "torrent"),
        Action("settings", "Settings", "Set.", "⚙", "lock"),
        Action("back", "Back", "Back", "‹", "forward"),
        Action("forward", "Forward", "Fwd", "›", "back"),
        Action("newtab", "New tab", "New", "＋", "secrettab"),
        Action("secrettab", "Secret tab", "Secret", "🕶", "newtab"),
        Action("find", "Find in page", "Find", "🔎", "search"),
        Action("reload", "Reload", "Reload", "↻", "reader"),
        Action("bookmarks", "Bookmarks", "Marks", "🔖", "history"),
        Action("history", "History", "Hist.", "🕘", "downloads"),
        Action("scripts", "Userscripts", "Scripts", "📜", "scan"),
        Action("scan", "Scan QR/OCR", "Scan", "▣", "scripts"),
        Action("reader", "Reader", "Reader", "📖", "listen"),
        Action("translate", "Translate", "Transl.", "🌐", "reader"),
        Action("listen", "Listen", "Listen", "🔊", "reader"),
        Action("videos", "Videos", "Videos", "🎬", "downloads"),
        Action("torrent", "Torrent", "Torrent", "🧲", "downloads"),
        Action("lock", "Lock now", "Lock", "🔐", "settings")
    )

    fun byId(id: String): Action = ACTIONS.firstOrNull { it.id == id } ?: ACTIONS.first()
}
