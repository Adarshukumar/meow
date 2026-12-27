package app.rago.browser

import android.os.Handler
import android.os.Looper
import android.webkit.ValueCallback
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONTokener
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * Translation via the MyMemory public API (same service the web build uses).
 * Page translation: collect text nodes → translate each (≤60, ~500 chars
 * per request) → rewrite nodes in DOM order. Selection/text translation is
 * a direct API call. All network work happens off the main thread.
 */
object TranslateEngine {

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "rago-translate").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    fun translateText(text: String, from: String, to: String, cb: (String?) -> Unit) {
        io.execute {
            val result = try { fetch(text.take(480), from, to) } catch (_: Exception) { null }
            main.post { cb(result) }
        }
    }

    private fun fetch(text: String, from: String, to: String): String? {
        val pair = URLEncoder.encode("$from|$to", "UTF-8")
        val url = "https://api.mymemory.translated.net/get?q=${URLEncoder.encode(text, "UTF-8")}&langpair=$pair"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 20000
            setRequestProperty("User-Agent", "RAGO-Android")
        }
        val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        return org.json.JSONObject(body).optJSONObject("responseData")?.optString("translatedText")?.takeIf { it.isNotBlank() }
    }

    /**
     * Translate the visible page in-place. [onDone] receives the number of
     * blocks replaced (-1 when the page couldn't be read).
     */
    fun translatePage(webView: WebView, from: String, to: String, onDone: (Int) -> Unit) {
        webView.evaluateJavascript(JsInject.COLLECT_TEXT_JS, ValueCallback { raw ->
            val texts: List<String> = try {
                val decoded = JSONTokener(raw ?: "[]").nextValue() as? String ?: "[]"
                val arr = JSONArray(decoded)
                List(arr.length()) { arr.optString(it) }
            } catch (_: Exception) { emptyList() }

            if (texts.isEmpty()) { onDone(-1); return@ValueCallback }

            io.execute {
                val translated = texts.map { text ->
                    try { fetch(text, from, to) ?: text } catch (_: Exception) { text }
                }
                main.post {
                    webView.evaluateJavascript(JsInject.applyTextJs(translated)) { applied ->
                        val n = applied?.toIntOrNull() ?: translated.size
                        onDone(n)
                    }
                }
            }
        })
    }
}
