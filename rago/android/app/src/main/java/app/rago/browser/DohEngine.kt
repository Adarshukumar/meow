package app.rago.browser

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * DNS-over-HTTPS resolver helpers — Soul's "VPN" is a DoH tunnel
 * (18 presets or custom URL). This engine resolves the configured preset
 * to a live endpoint and runs real JSON-API queries (Settings → DoH →
 * Test resolver), the same protocol the web build's /api/doh speaks.
 */
object DohEngine {

    val PRESETS: LinkedHashMap<String, String> = linkedMapOf(
        "cloudflare" to "https://cloudflare-dns.com/dns-query",
        "google" to "https://dns.google/resolve",
        "quad9" to "https://dns.quad9.net/dns-query",
        "nextdns" to "https://dns.nextdns.io/dns-query",
        "opendns" to "https://doh.opendns.com/dns-query",
        "adguard" to "https://dns.adguard-dns.com/dns-query"
    )

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "rago-doh").apply { isDaemon = true } }

    fun serverUrl(): String {
        val preset = RagoPrefs.str("dohPreset", "cloudflare")
        return if (preset == "custom") {
            RagoPrefs.str("dohCustom").ifBlank { PRESETS["cloudflare"]!! }
        } else PRESETS[preset] ?: PRESETS["cloudflare"]!!
    }

    /** Live query; [cb] gets "name → ip1, ip2" or an error message. */
    fun test(name: String = "example.com", type: String = "A", cb: (String) -> Unit) {
        io.execute {
            val result = try {
                val url = serverUrl() + "?name=" + URLEncoder.encode(name, "UTF-8") + "&type=" + type
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000; readTimeout = 15000
                    setRequestProperty("Accept", "application/dns-json")
                    setRequestProperty("User-Agent", "RAGO-Android")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                val answers = JSONObject(body).optJSONArray("Answer")
                val data = mutableListOf<String>()
                if (answers != null) for (i in 0 until answers.length()) {
                    answers.optJSONObject(i)?.optString("data")?.let { data.add(it) }
                }
                if (data.isEmpty()) "No answer from ${serverUrl()} (Status in raw response)"
                else "$name → ${data.joinToString(", ")}"
            } catch (e: Exception) {
                "Test failed: ${e.message}"
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { cb(result) }
        }
    }
}
