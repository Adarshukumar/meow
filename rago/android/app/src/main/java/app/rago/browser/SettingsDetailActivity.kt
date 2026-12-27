package app.rago.browser

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ActivitySettingsDetailBinding
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * One settings category, rendered from SettingsCatalog. SWITCH rows write
 * prefs directly; SELECT/TEXT/RANGE/PERCENT open small dialogs; ACTION rows
 * run real operations (backup export/import, DoH test, data clearing…).
 */
class SettingsDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsDetailBinding
    private lateinit var category: SettingsCatalog.Category
    private val db: RagoDb by lazy { RagoDb.get(this) }
    private var tts: TtsEngine? = null
    private val io = Executors.newCachedThreadPool { r -> Thread(r, "rago-settings-io").apply { isDaemon = true } }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val importLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        io.execute {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val result = if (text.isBlank()) "File was empty" else BackupEngine.importJson(this, db, text)
                mainHandler.post { toast("$result — restart RAGO for a full refresh") }
            } catch (e: Exception) {
                mainHandler.post { toast("Import failed: ${e.message}") }
            }
        }
    }

    private val folderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: Exception) { }
        RagoPrefs.setStr("torrentFolder", uri.toString())
        toast("Folder saved. Torrent downloads currently stream into the app torrent folder.")
        refreshList()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        category = SettingsCatalog.byId(intent.getStringExtra(EXTRA_CATEGORY) ?: "home")
        binding.detailTitle.text = category.title
        binding.detailDesc.text = category.desc
        binding.detailBack.setOnClickListener { finish() }
        binding.detailList.layoutManager = LinearLayoutManager(this)
        refreshList()
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    /* ── List rendering ─────────────────────────────────────────── */

    private fun refreshList() {
        binding.detailList.adapter = Adapter()
    }

    private inner class RowHolder(
        val titleView: TextView,
        val subView: TextView,
        val switchView: Switch?
    ) : RecyclerView.ViewHolder(
        LinearLayout(this@SettingsDetailActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF121A2C.toInt())
            setPadding(42, 30, 42, 30)
            layoutParams = RecyclerView.LayoutParams(-1, -2)
        }
    ) {
        init {
            val texts = LinearLayout(this@SettingsDetailActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            titleView.textSize = 15f
            titleView.setTextColor(0xFFEEF2FF.toInt())
            subView.textSize = 12f
            subView.setTextColor(0xFF9AA7C2.toInt())
            subView.setPadding(0, 6, 0, 0)
            texts.addView(titleView); texts.addView(subView)
            (itemView as LinearLayout).addView(texts)
        }
    }

    private inner class Adapter : RecyclerView.Adapter<RowHolder>() {
        override fun getItemCount() = category.rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowHolder {
            val title = TextView(parent.context)
            val sub = TextView(parent.context)
            return RowHolder(title, sub, null)
        }

        override fun onBindViewHolder(holder: RowHolder, position: Int) {
            val row = category.rows[position]
            holder.titleView.text = row.title
            holder.subView.text = subtitle(row)
            val root = holder.itemView as LinearLayout
            if (root.childCount > 1) root.removeViews(1, root.childCount - 1) // drop previous trailing control
            root.setOnClickListener(null)
            when (row.kind) {
                SettingsCatalog.Kind.SWITCH -> {
                    val sw = Switch(this@SettingsDetailActivity).apply {
                        isChecked = RagoPrefs.bool(row.key, row.defBool)
                        setOnCheckedChangeListener { _, checked ->
                            RagoPrefs.setBool(row.key, checked)
                            holder.subView.text = if (checked) "On" else "Off"
                        }
                    }
                    root.addView(sw)
                }
                else -> {
                    val chevron = TextView(this@SettingsDetailActivity).apply {
                        text = "›"; textSize = 20f; setTextColor(0xFF66738D.toInt())
                    }
                    root.addView(chevron)
                    root.isClickable = true
                    root.setOnClickListener { onRowTap(row) }
                }
            }
        }
    }

    private fun subtitle(row: SettingsCatalog.Row): String = when (row.kind) {
        SettingsCatalog.Kind.SWITCH -> if (RagoPrefs.bool(row.key, row.defBool)) "On" else "Off"
        SettingsCatalog.Kind.SELECT -> {
            val cur = RagoPrefs.str(row.key, row.defStr)
            row.options.firstOrNull { it.first == cur }?.second ?: cur
        }
        SettingsCatalog.Kind.TEXT -> RagoPrefs.str(row.key, row.defStr).ifBlank { "Not set" }
        SettingsCatalog.Kind.RANGE -> "${RagoPrefs.int(row.key, row.defInt)}%"
        SettingsCatalog.Kind.PERCENT -> "${(RagoPrefs.float(row.key, row.defFloat) * 100).toInt()}%"
        SettingsCatalog.Kind.ACTION -> when (row.action) {
            "pickVoice" -> RagoPrefs.str("ttsVoice").ifBlank { "System default" }
            "torrentFolder" -> RagoPrefs.str("torrentFolder").ifBlank { "App torrent folder" }
            "adblockStats" -> "${AdBlock.hostCount()} hosts loaded"
            "appIcon" -> RagoPrefs.str("appIcon", "Light")
            "bottomBarCatalogue" -> RagoPrefs.str("bottomBarButtons", BottomBarCatalogue.DEFAULT)
                .split(",").joinToString(" · ") { BottomBarCatalogue.byId(it.trim()).short }
            "appIcon" -> RagoPrefs.str("appIcon", "Light")
            "bottomBarCatalogue" -> RagoPrefs.str("bottomBarButtons", BottomBarCatalogue.DEFAULT)
                .split(",").joinToString(" · ") { BottomBarCatalogue.byId(it.trim()).short }
            else -> ""
        }
    }

    private fun onRowTap(row: SettingsCatalog.Row) {
        when (row.kind) {
            SettingsCatalog.Kind.SELECT -> showSelectDialog(row)
            SettingsCatalog.Kind.TEXT -> showTextDialog(row)
            SettingsCatalog.Kind.RANGE -> showRangeDialog(row, percent = false)
            SettingsCatalog.Kind.PERCENT -> showRangeDialog(row, percent = true)
            SettingsCatalog.Kind.ACTION -> runAction(row.action)
            SettingsCatalog.Kind.SWITCH -> Unit
        }
    }

    /* ── Dialog editors ─────────────────────────────────────────── */

    private fun paddedBox(vararg views: View): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            views.forEach { addView(it) }
        }

    private fun showSelectDialog(row: SettingsCatalog.Row) {
        val labels = row.options.map { it.second }.toTypedArray()
        val current = RagoPrefs.str(row.key, row.defStr)
        val checked = row.options.indexOfFirst { it.first == current }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(row.title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                RagoPrefs.setStr(row.key, row.options[which].first)
                dialog.dismiss()
                refreshList()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showTextDialog(row: SettingsCatalog.Row) {
        val input = EditText(this).apply {
            hint = row.title
            setText(RagoPrefs.str(row.key, row.defStr))
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle(row.title)
            .setView(paddedBox(input))
            .setPositiveButton("Save") { _, _ ->
                RagoPrefs.setStr(row.key, input.text.toString().trim())
                refreshList()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRangeDialog(row: SettingsCatalog.Row, percent: Boolean) {
        val current = if (percent) (RagoPrefs.float(row.key, row.defFloat) * 100).toInt()
        else RagoPrefs.int(row.key, row.defInt)
        val valueLabel = TextView(this).apply { text = "$current%"; textSize = 16f }
        // SeekBar.setMin needs API 26; offset by row.min instead (minSdk 24).
        val bar = SeekBar(this).apply {
            max = (row.max - row.min).coerceAtLeast(1)
            progress = (current - row.min).coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { valueLabel.text = "${p + row.min}%" }
                override fun onStartTrackingTouch(sb: SeekBar?) { }
                override fun onStopTrackingTouch(sb: SeekBar?) { }
            })
        }
        AlertDialog.Builder(this)
            .setTitle(row.title)
            .setView(paddedBox(valueLabel, bar))
            .setPositiveButton("Save") { _, _ ->
                val value = bar.progress + row.min
                if (percent) RagoPrefs.setFloat(row.key, value / 100f)
                else RagoPrefs.setInt(row.key, value)
                refreshList()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /* ── Actions ────────────────────────────────────────────────── */

    private fun runAction(id: String) {
        when (id) {
            "siteHelp" -> infoDialog("Per-site settings",
                "Tap the 🔒 (or ⚠) in the address bar. Each site can override JavaScript, adblock and user-agent independently — saved per host and applied on reload.")
            "adhosts" -> startActivity(Intent(this, AdHostsActivity::class.java))
            "adblockSubs" -> showSubscriptions()
            "adblockStats" -> infoDialog("Adblock", "${AdBlock.hostCount()} blocked hosts are loaded (seed list + your custom hosts + subscriptions).")
            "clearHistory" -> confirm("Clear history?", "All ${db.history().size} entries will be deleted.") {
                db.clearHistory(); toast("History cleared")
            }
            "clearCookies" -> {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                toast("Cookies cleared")
            }
            "clearCache" -> confirm("Clear cache?", "Web cache and local storage data will be deleted.") {
                clearCacheNow(); toast("Cache cleared — pages will reload fresh")
            }
            "clearAllData" -> confirm("Clear all browsing data?",
                "History, download records, saved passwords, cookies and cache.") {
                db.clearHistory(); db.clearDownloads(); db.clearPasswords()
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                clearCacheNow()
                toast("Browsing data cleared — restart RAGO for a clean slate")
            }
            "setPin" -> showSetPin()
            "lockNow" -> if (!RagoPrefs.hasPin()) toast("Set a PIN first")
                else startActivity(Intent(this, LockActivity::class.java))
            "openPasswords" -> startActivity(Intent(this, PasswordsActivity::class.java))
            "exportPasswords" -> confirm("Export passwords?",
                "This writes a PLAIN-TEXT JSON file with every saved password. Keep it private.") { exportPasswords() }
            "clearPasswords" -> confirm("Delete all saved passwords?", "This cannot be undone.") {
                db.clearPasswords(); toast("Password vault emptied")
            }
            "openDownloads" -> startActivity(Intent(this, DownloadsActivity::class.java))
            "clearDlRecords" -> confirm("Clear download records?", "Files saved in Downloads are not deleted — only RAGO's list.") {
                db.clearDownloads(); toast("Records cleared")
            }
            "torrentFolder" -> folderLauncher.launch(null)
            "torOpen" -> startActivity(Intent(this, TorrentActivity::class.java))
            "castHelp" -> infoDialog("Cast", CastEngine.statusText(null))
            "openScripts" -> startActivity(Intent(this, ScriptsActivity::class.java))
            "readerHelp" -> infoDialog("Reader",
                "Open any article, then tap Reader in the site bar. Extraction runs on-device; if a page has no article text you'll see a message instead of a blank view.")
            "pickVoice" -> showVoicePicker()
            "dohTest" -> showDohTest()
            "backupExport" -> exportBackup()
            "backupImport" -> importLauncher.launch("*/*")
            "resetSettings" -> confirm("Reset all settings?",
                "Preferences, per-site settings and the PIN are cleared. Bookmarks/history/passwords/scripts are kept.") {
                RagoPrefs.raw().edit().clear().apply()
                toast("Settings reset — restart RAGO")
                refreshList()
            }
            "storageInfo" -> showStorageInfo()
            "appInfo" -> showAppInfo()
            "bottomBarCatalogue" -> showBottomBarCatalogue()
            "appIcon" -> showAppIconPicker()
            "replayWelcome" -> {
                RagoPrefs.setBool("welcomeDone", false)
                startActivity(Intent(this, WelcomeActivity::class.java))
                refreshList()
            }
        }
    }

    private fun showSubscriptions() {
        val subs = RagoPrefs.str("adblockSubs").split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        val input = EditText(this).apply { hint = "Filter list URL (hosts / AdBlock format)" }
        val box = paddedBox(TextView(this).apply {
            text = if (subs.isEmpty()) "No subscriptions yet." else "Active:\n" + subs.joinToString("\n")
        }, input)
        AlertDialog.Builder(this)
            .setTitle("Filter subscriptions")
            .setView(box)
            .setPositiveButton("Add & fetch") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isEmpty()) return@setPositiveButton
                toast("Fetching filter list…")
                AdBlock.fetchSubscription(url) { count ->
                    mainHandler.post {
                        if (count > 0) {
                            subs.add(url)
                            RagoPrefs.setStr("adblockSubs", subs.joinToString(","))
                            toast("$count hosts added from subscription")
                        } else toast("Nothing could be parsed from that URL")
                        refreshList()
                    }
                }
            }
            .setNeutralButton("Remove one…") { _, _ -> showRemoveSubscription(subs) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showRemoveSubscription(subs: MutableList<String>) {
        if (subs.isEmpty()) { toast("No subscriptions to remove"); return }
        AlertDialog.Builder(this)
            .setTitle("Remove subscription")
            .setItems(subs.toTypedArray()) { _, which ->
                subs.removeAt(which)
                RagoPrefs.setStr("adblockSubs", subs.joinToString(","))
                toast("Removed — restart RAGO to unload its hosts")
                refreshList()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSetPin() {
        val current = EditText(this).apply { hint = "Current PIN (if set)"; inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val newPin = EditText(this).apply { hint = "New PIN (4–6 digits)"; inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val again = EditText(this).apply { hint = "Repeat new PIN"; inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val box = paddedBox(current, newPin, again)
        AlertDialog.Builder(this)
            .setTitle("Set PIN")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                if (RagoPrefs.hasPin() && !PinUtil.verify(current.text.toString())) {
                    toast("Current PIN is wrong"); return@setPositiveButton
                }
                val pin = newPin.text.toString()
                if (pin.length !in 4..6 || pin.any { !it.isDigit() }) { toast("PIN must be 4–6 digits"); return@setPositiveButton }
                if (pin != again.text.toString()) { toast("PINs don't match"); return@setPositiveButton }
                RagoPrefs.setPinHash(PinUtil.hash(pin))
                toast("PIN saved")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun exportPasswords() {
        io.execute {
            try {
                val arr = JSONArray()
                db.passwords().forEach {
                    arr.put(JSONObject().put("host", it.host).put("user", it.user).put("pass", it.pass).put("ts", it.ts))
                }
                val dir = getExternalFilesDir("Download") ?: filesDir
                val file = File(dir, "rago-passwords-export.json")
                file.writeText(arr.toString(2))
                mainHandler.post { shareFile(file, "passwords export") }
            } catch (e: Exception) {
                mainHandler.post { toast("Export failed: ${e.message}") }
            }
        }
    }

    private fun showVoicePicker() {
        val engine = tts ?: TtsEngine(this).also { tts = it }
        val names = engine.voices().map { it.name }.distinct()
        if (names.isEmpty()) { toast("Voices not ready yet — wait a moment and retry"); return }
        AlertDialog.Builder(this)
            .setTitle("TTS voice")
            .setItems(names.toTypedArray()) { _, which ->
                RagoPrefs.setStr("ttsVoice", names[which])
                toast("Voice: ${names[which].take(40)}")
                refreshList()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDohTest() {
        val input = EditText(this).apply { hint = "Hostname"; setText("example.com") }
        AlertDialog.Builder(this)
            .setTitle("Test ${DohEngine.serverUrl()}")
            .setView(paddedBox(input))
            .setPositiveButton("Test") { _, _ ->
                val name = input.text.toString().trim().ifBlank { "example.com" }
                toast("Querying resolver…")
                DohEngine.test(name) { result -> infoDialog("DoH result", result) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun exportBackup() {
        io.execute {
            try {
                val json = BackupEngine.exportJson(this, db)
                val dir = getExternalFilesDir("Download") ?: filesDir
                val file = File(dir, "rago-backup.json")
                file.writeText(json)
                mainHandler.post {
                    toast("Backup written")
                    shareFile(file, "RAGO backup")
                }
            } catch (e: Exception) {
                mainHandler.post { toast("Export failed: ${e.message}") }
            }
        }
    }

    private fun shareFile(file: File, label: String) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, label))
        } catch (_: Exception) {
            toast("Saved to ${file.absolutePath}")
        }
    }

    private fun showStorageInfo() {
        val dbFile = getDatabasePath("ragoDB")
        val torrentDir = TorrentEngine.downloadDir(this)
        val text = buildString {
            appendLine("Database: ${formatSize(dbFile.length())}")
            appendLine("Cache: ${formatSize(dirSize(cacheDir))}")
            appendLine("Torrent folder: ${formatSize(dirSize(torrentDir))}")
            appendLine("App downloads: ${formatSize(dirSize(getExternalFilesDir("Download") ?: filesDir))}")
            appendLine("Blocked hosts loaded: ${AdBlock.hostCount()}")
            appendLine("Bookmarks: ${db.bookmarks().size} · History: ${db.history(limit = 100000).size} · Passwords: ${db.passwords().size} · Scripts: ${db.scripts().size}")
        }
        infoDialog("Storage usage", text)
    }

    private fun showAppInfo() {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Exception) { "?" }
        infoDialog("About RAGO",
            "RAGO Browser $version (Android)\n\n" +
                "Per-tab WebViews with adblock, userscripts (GM_*), media sniffer, reader mode, translation, TTS, torrent streaming (libtorrent), DoH resolver tests, QR/OCR scanning and one-file backup.\n\n" +
                "Independent implementation inspired by Soul Browser's feature set — no Soul code or assets. Passwords are stored locally only; the vault is not encrypted (see Settings → Security).")
    }

    /** Adaptive bottom-bar assignment with live preview (Bare toolbar-settings parity). */
    private fun showBottomBarCatalogue() {
        val slots = (RagoPrefs.str("bottomBarButtons", BottomBarCatalogue.DEFAULT)
            .split(",").map { it.trim().lowercase() } + BottomBarCatalogue.DEFAULT.split(","))
            .distinct().take(5).toMutableList()
        while (slots.size < 5) slots.add("home")
        val preview = TextView(this).apply {
            textSize = 14f; setTextColor(0xFFAEBFE2.toInt()); setPadding(0, 0, 0, 16)
        }
        fun labels(): String = slots.joinToString(" · ") { BottomBarCatalogue.byId(it).short }
        fun save() { RagoPrefs.setStr("bottomBarButtons", slots.joinToString(",")) }
        val rowsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun rebuildRows() {
            preview.text = "Preview:  " + labels()
            rowsBox.removeAllViews()
            slots.forEachIndexed { index, id ->
                val a = BottomBarCatalogue.byId(id)
                val row = TextView(this@SettingsDetailActivity).apply {
                    text = "Slot ${index + 1}:  ${a.icon} ${a.label}   ›"
                    textSize = 15f; setTextColor(0xFFEEF2FF.toInt())
                    setPadding(0, 28, 0, 28)
                    isClickable = true
                    setOnClickListener {
                        val labelsArr = BottomBarCatalogue.ACTIONS.map { "${it.icon} ${it.label}" }.toTypedArray()
                        val checked = BottomBarCatalogue.ACTIONS.indexOfFirst { it.id == slots[index] }.coerceAtLeast(0)
                        AlertDialog.Builder(this@SettingsDetailActivity)
                            .setTitle("Slot ${index + 1} action")
                            .setSingleChoiceItems(labelsArr, checked) { dialog, which ->
                                slots[index] = BottomBarCatalogue.ACTIONS[which].id
                                save(); rebuildRows(); dialog.dismiss()
                            }
                            .setNegativeButton("Cancel", null).show()
                    }
                }
                rowsBox.addView(row)
            }
        }
        rebuildRows()
        AlertDialog.Builder(this)
            .setTitle("Bottom bar buttons")
            .setMessage("Tap a slot to assign an action. Long-press a bar button for its secondary action; swipe along the bar to switch tabs.")
            .setView(paddedBox(preview, rowsBox))
            .setPositiveButton("Done") { _, _ -> refreshList() }
            .show()
    }

    /** Launcher icon variants via activity-alias toggling (Light / Dark / Retro). */
    private fun showAppIconPicker() {
        val options = listOf("Light" to "", "Dark" to "Dark", "Retro" to "Retro")
        val current = RagoPrefs.str("appIcon", "Light")
        AlertDialog.Builder(this)
            .setTitle("App icon")
            .setSingleChoiceItems(options.map { it.first }.toTypedArray(),
                options.indexOfFirst { it.first == current }.coerceAtLeast(0)) { dialog, which ->
                val (label, suffix) = options[which]
                applyAppIcon(suffix)
                RagoPrefs.setStr("appIcon", label)
                dialog.dismiss(); refreshList()
                toast("Icon: $label (launcher may take a moment to refresh)")
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun applyAppIcon(suffix: String) {
        try {
            val pm = packageManager
            listOf("", "Dark", "Retro").forEach { s ->
                val cn = android.content.ComponentName(this, "app.rago.browser.SplashActivity$s")
                val state = if (s == suffix) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                pm.setComponentEnabledSetting(cn, state, android.content.pm.PackageManager.DONT_KILL_APP)
            }
        } catch (_: Exception) { }
    }

    /* ── Helpers ────────────────────────────────────────────────── */

    private fun clearCacheNow() {
        try { WebStorage.getInstance().deleteAllData() } catch (_: Exception) { }
        deleteTree(cacheDir)
    }

    private fun deleteTree(dir: File) {
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) deleteTree(child) else child.delete()
        }
    }

    private fun dirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var v = bytes.toDouble(); var i = 0
        while (v >= 1024 && i < 3) { v /= 1024; i++ }
        return "${if (v >= 10 || i == 0) v.toInt().toString() else String.format("%.1f", v)} ${units[i]}"
    }

    private fun confirm(title: String, message: String, action: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title).setMessage(message)
            .setPositiveButton("Yes") { _, _ -> action() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun infoDialog(title: String, message: String) {
        AlertDialog.Builder(this)
            .setTitle(title).setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        const val EXTRA_CATEGORY = "category"
    }
}
