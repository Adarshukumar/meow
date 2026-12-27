package app.rago.browser

import android.net.Uri

/**
 * URL classification + search engines — shared by the omnibox, home search
 * and intent handling. Same engine table as the web release.
 */
object RagoLinks {

    val ENGINES: Map<String, String> = linkedMapOf(
        "google" to "https://www.google.com/search?q=%s",
        "bing" to "https://www.bing.com/search?q=%s",
        "duckduckgo" to "https://duckduckgo.com/?q=%s",
        "yandex" to "https://yandex.com/search/?text=%s",
        "baidu" to "https://www.baidu.com/s?wd=%s",
        "mojeek" to "https://www.mojeek.com/search?q=%s"
    )

    fun searchUrl(query: String): String {
        val engine = RagoPrefs.str("engine", "google")
        val template = if (engine == "custom") {
            RagoPrefs.str("customEngine", ENGINES["duckduckgo"]!!)
        } else ENGINES[engine] ?: ENGINES["google"]!!
        return template.replace("%s", Uri.encode(query))
    }

    fun looksLikeUrl(text: String): Boolean {
        if (text.contains(' ') || text.contains('\n')) return false
        return text.matches(Regex("[\\w-]+(\\.[\\w-]+)+([/?#].*)?")) ||
            text.matches(Regex("(localhost|127\\.\\d+\\.\\d+\\.\\d+)(:\\d+)?([/?#].*)?")) ||
            text.matches(Regex("[\\w-]+:\\d+([/?#].*)?"))
    }

    /** Normalize user input to a navigable URL (search when it isn't one). */
    fun normalize(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        return when {
            text.startsWith("http://", true) || text.startsWith("https://", true) -> text
            text.startsWith("magnet:?") -> text
            looksLikeUrl(text) -> "https://$text"
            else -> searchUrl(text)
        }
    }

    fun hostOf(url: String): String = AdBlock.hostOf(url) ?: ""

    /** Short human label for a URL (host, or first path segment). */
    fun labelOf(url: String): String {
        val host = hostOf(url)
        if (host.isNotEmpty()) return host
        return try { Uri.parse(url).path?.trim('/')?.substringBefore('/') ?: url } catch (_: Exception) { url }
    }
}
