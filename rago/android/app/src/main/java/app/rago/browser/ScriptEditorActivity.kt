package app.rago.browser

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import app.rago.browser.databinding.ActivityScriptEditorBinding
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Userscript editor — code, direct .user.js fetch, save (metadata parsed on save). */
class ScriptEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityScriptEditorBinding
    private val db: RagoDb by lazy { RagoDb.get(this) }
    private var existingId: Long = -1L
    private var enabled: Boolean = true
    private val io = Executors.newCachedThreadPool { r -> Thread(r, "rago-script-io").apply { isDaemon = true } }
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScriptEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        existingId = intent.getLongExtra(EXTRA_ID, -1L)

        val existing = if (existingId > 0) db.script(existingId) else null
        if (existing != null) {
            enabled = existing.enabled
            binding.editorTitle.text = "Edit script"
            binding.scriptCode.setText(existing.code)
        } else {
            binding.editorTitle.text = "New userscript"
            binding.scriptCode.setText(TEMPLATE)
        }

        binding.scriptCancelBtn.setOnClickListener { finish() }
        binding.scriptSaveBtn.setOnClickListener { save() }
        binding.scriptFetchBtn.setOnClickListener { fetchFromUrl() }
    }

    private fun fetchFromUrl() {
        val url = binding.scriptUrlInput.text.toString().trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, "Enter a direct .user.js URL", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Fetching…", Toast.LENGTH_SHORT).show()
        io.execute {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000; readTimeout = 20000
                    setRequestProperty("User-Agent", "RAGO-Android")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                mainHandler.post {
                    binding.scriptCode.setText(body)
                    Toast.makeText(this, "Script fetched (${body.length} chars)", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                mainHandler.post { Toast.makeText(this, "Fetch failed: ${e.message}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun save() {
        val code = binding.scriptCode.text.toString()
        if (code.isBlank()) {
            Toast.makeText(this, "Nothing to save", Toast.LENGTH_SHORT).show()
            return
        }
        val meta = ScriptMeta.parse(code)
        val entry = ScriptEntry(id = if (existingId > 0) existingId else 0, name = meta.name, code = code, enabled = enabled)
        db.saveScript(entry)
        Toast.makeText(this, "Saved: ${meta.name}", Toast.LENGTH_SHORT).show()
        finish()
    }

    companion object {
        const val EXTRA_ID = "script_id"
        private const val TEMPLATE = """// ==UserScript==
// @name New script
// @match *://*/*
// @version 1
// ==/UserScript==

(function() {
    // Your code runs here at document-end.
    // GM_xmlhttpRequest / GM_getValue etc. are provided when
    // Settings → Userscripts → GM_* APIs is on.
})();
"""
    }
}
