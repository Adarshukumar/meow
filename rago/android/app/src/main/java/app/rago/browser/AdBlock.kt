package app.rago.browser

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Host-level adblock — the Android-native equivalent of Soul's
 * LocalWebViewClient.shouldInterceptRequest + DbAdsCmd host lists.
 * Runs inside WebEngine's client: any *subresource* whose host matches a
 * blocked domain gets an empty response without touching the network.
 * Main-frame navigations are never blocked (tapping an ad link still loads
 * the landing page, exactly like Soul).
 */
object AdBlock {

    /** Seed hosts (same list the RAGO server ships for the web build). */
    private val seedHosts = setOf(
        "doubleclick.net", "googlesyndication.com", "google-analytics.com",
        "googletagmanager.com", "amazon-adsystem.com", "adnxs.com",
        "rubiconproject.com", "pubmatic.com", "openx.net", "criteo.com",
        "taboola.com", "outbrain.com", "scorecardresearch.com",
        "connect.facebook.net", "ads.yahoo.com", "adsafeprotected.com", "moatads.com"
    )

    @Volatile
    private var blocked: Set<String> = seedHosts

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "rago-adblock-io").apply { isDaemon = true } }

    fun init(context: Context) {
        val custom = RagoPrefs.customAdHosts()
        blocked = seedHosts + custom
    }

    fun isEnabled(): Boolean = RagoPrefs.adblockEnabled()

    fun hostCount(): Int = blocked.size

    /** True when [url]'s host (or any parent domain) is on the blocklist. */
    fun shouldBlock(url: String): Boolean {
        if (!isEnabled()) return false
        val host = hostOf(url) ?: return false
        if (blocked.contains(host)) return true
        // parent-domain suffix match: ads.doubleclick.net → doubleclick.net
        var h = host
        while (true) {
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
            if (blocked.contains(h)) return true
            if (!h.contains('.')) return false
        }
    }

    fun hostOf(url: String): String? {
        // android.net.Uri is fine here, but keep this dependency-light & testable.
        val afterScheme = url.substringAfter("://", url)
        val hostPort = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = hostPort.substringBefore(':').lowercase().trim()
        return host.ifEmpty { null }
    }

    /** Parse an AdBlock-style filter list into bare hosts. */
    fun parseFilterList(text: String): Set<String> {
        val out = HashSet<String>()
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            val host = when {
                line.startsWith("||") -> line.removePrefix("||").substringBefore('^').substringBefore('/')
                line.matches(Regex("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")) -> line
                else -> null
            }
            if (!host.isNullOrBlank() && host.contains('.')) out.add(host.lowercase())
        }
        return out
    }

    /** Merge hosts into the custom set (persisted) and the live blocklist. */
    fun addHosts(hosts: Set<String>) {
        val merged = RagoPrefs.customAdHosts() + hosts
        RagoPrefs.setCustomAdHosts(merged)
        blocked = seedHosts + merged
    }

    fun clearCustomHosts() {
        RagoPrefs.setCustomAdHosts(emptySet())
        blocked = seedHosts
    }

    /** Download a subscription list on a background thread, then report the host count (-1 on failure). */
    fun fetchSubscription(url: String, onDone: (Int) -> Unit) {
        io.execute {
            val result: Int = try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000; readTimeout = 30000
                    setRequestProperty("User-Agent", "RAGO-Android")
                }
                val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                val hosts = parseFilterList(text)
                addHosts(hosts)
                hosts.size
            } catch (_: Exception) {
                -1
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { onDone(result) }
        }
    }

    const val EASYLIST_URL = "https://easylist.to/easylist/easylist.txt"
    const val EASYPRIVACY_URL = "https://easylist.to/easylist/easyprivacy.txt"
    const val UBO_URL = "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt"
}
