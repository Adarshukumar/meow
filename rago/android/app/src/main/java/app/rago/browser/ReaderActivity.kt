package app.rago.browser

import android.os.Bundle
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import app.rago.browser.databinding.ActivityReaderBinding

/** Hand-off from MainActivity's READER_JS extraction (same-process singleton). */
object ReaderHolder {
    @Volatile var title: String = ""
    @Volatile var html: String = ""
    @Volatile var text: String = ""
}

/** Reader mode — clean article in a paper-styled WebView with Listen (TTS). */
class ReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReaderBinding
    private var tts: TtsEngine? = null
    private var speaking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.readerBack.setOnClickListener { finish() }

        val wv: WebView = binding.readerWeb
        wv.settings.javaScriptEnabled = false
        wv.settings.loadWithOverviewMode = true
        wv.settings.useWideViewPort = true
        wv.setBackgroundColor(0xFFF7F3EA.toInt())

        val doc = buildDocument()
        wv.loadDataWithBaseURL(null, doc, "text/html", "UTF-8", null)

        binding.readerTtsBtn.setOnClickListener { toggleListen() }
    }

    private fun buildDocument(): String {
        val title = ReaderHolder.title.ifBlank { "Reader" }
        val bodyHtml = ReaderHolder.html.takeIf { it.isNotBlank() } ?: run {
            ReaderHolder.text.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("") { "<p>${escape(it)}</p>" }
                .ifBlank { "<p>Nothing to show.</p>" }
        }
        return """
            <!doctype html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>${escape(title)}</title>
            <style>
              body{background:#F7F3EA;color:#1c1a16;font-family:Georgia,'Times New Roman',serif;
                   margin:0;padding:20px 18px 48px;line-height:1.65;font-size:17px}
              h1{font-size:24px;line-height:1.3;margin:8px 0 16px}
              p{margin:0 0 14px} img{max-width:100%;height:auto;border-radius:8px}
              a{color:#6d28d9} blockquote{border-left:3px solid #c9b896;margin:14px 0;padding:2px 14px;color:#4a4232}
            </style></head><body>
            <h1>${escape(title)}</h1>
            $bodyHtml
            </body></html>
        """.trimIndent()
    }

    private fun escape(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun toggleListen() {
        if (speaking) {
            tts?.stop(); speaking = false
            binding.readerTtsBtn.text = "Listen"
            return
        }
        val text = ReaderHolder.text
        if (text.isBlank()) return
        val engine = tts ?: TtsEngine(this).also { tts = it }
        engine.speak(text)
        speaking = true
        binding.readerTtsBtn.text = "Stop"
    }

    override fun onDestroy() {
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TITLE = "title"
    }
}
