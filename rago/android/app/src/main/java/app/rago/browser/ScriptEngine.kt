package app.rago.browser

import android.webkit.WebView
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Userscript engine — Soul runs Tampermonkey-style scripts with GM APIs;
 * RAGO implements the same contract:
 *  - scripts stored in RagoDb.scripts (id, name, code, enabled)
 *  - @match/@include glob filtering (ScriptMeta.matches)
 *  - GM shim injected before user code (JsInject.GM_SHIM_JS)
 *  - GM_xmlhttpRequest proxied through Kotlin HttpURLConnection
 *    (bypasses page CORS exactly like native GM), result returned via
 *    window.__ragoGmResult(...)
 */
object ScriptEngine {

    private val io = Executors.newCachedThreadPool { r -> Thread(r, "rago-gm-xhr").apply { isDaemon = true } }

    /** Glob pattern (`*` wildcard) → anchored Regex. */
    fun globToRegex(glob: String): Regex {
        val escaped = Regex.escape(glob).replace("\\*", ".*")
        return Regex("^$escaped$", RegexOption.IGNORE_CASE)
    }

    /**
     * Inject every enabled, matching script into [webView] for [url].
     * Secret tabs are skipped unless the user opted in (Settings → Scripts).
     */
    fun injectAll(db: RagoDb, webView: WebView, url: String, secret: Boolean) {
        if (!RagoPrefs.bool("scriptsEnabled", true)) return
        if (secret && !RagoPrefs.bool("scriptsInSecret", false)) return
        val matching = db.scripts().filter { it.enabled && it.meta.matches(url) }
        if (matching.isEmpty()) return
        val shim = if (RagoPrefs.bool("gmApis", true)) JsInject.GM_SHIM_JS else ""
        matching.forEach { script ->
            webView.evaluateJavascript(shim + "\n" + script.code, null)
        }
    }

    /**
     * Perform a GM_xmlhttpRequest on a background thread and deliver the
     * result back into [webView]. Called from RagoBridge.gmXhr.
     */
    fun handleGmXhr(webView: WebView, id: String, url: String, method: String, headersJson: String, data: String) {
        io.execute {
            var status = 0
            var body = ""
            var finalUrl = url
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = if (method.isBlank()) "GET" else method.uppercase()
                    connectTimeout = 20000; readTimeout = 30000
                    try {
                        val headers = JSONObject(headersJson.ifBlank { "{}" })
                        headers.keys().forEach { k -> setRequestProperty(k, headers.optString(k)) }
                    } catch (_: Exception) { }
                    if (data.isNotEmpty() && requestMethod != "GET") {
                        doOutput = true
                        OutputStreamWriter(outputStream, Charsets.UTF_8).use { it.write(data) }
                    }
                }
                status = conn.responseCode
                finalUrl = conn.url.toString()
                val stream = if (status >= 400) conn.errorStream else conn.inputStream
                body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() } } ?: ""
                conn.disconnect()
            } catch (_: Exception) {
                status = 0; body = ""
            }
            val js = "window.__ragoGmResult && window.__ragoGmResult(" +
                JSONObject.quote(id) + "," + status + "," +
                JSONObject.quote(body.take(200000)) + "," +
                JSONObject.quote(finalUrl) + ");"
            webView.post { webView.evaluateJavascript(js, null) }
        }
    }
}
