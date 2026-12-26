package com.swiftweb.browser.util

import java.net.URLEncoder

enum class SearchEngine(val key: String, val label: String, val template: String) {
    GOOGLE("google", "Google", "https://www.google.com/search?q=%s"),
    DDG("ddg", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    BING("bing", "Bing", "https://www.bing.com/search?q=%s");

    companion object {
        fun byKey(key: String): SearchEngine = values().firstOrNull { it.key == key } ?: GOOGLE
    }
}

object UrlUtils {

    /** Turns whatever the user typed into a loadable URL: a page address or a search. */
    fun toUrl(raw: String, engine: SearchEngine): String {
        val s = raw.trim()
        if (s.isEmpty()) return "about:blank"
        if (s.startsWith("http://") || s.startsWith("https://") || s.startsWith("about:")) return s

        val looksLikeHost = !s.contains(' ') && !s.endsWith('.') &&
            (s.contains('.') || s.startsWith("localhost"))
        return if (looksLikeHost) "https://$s" else engine.template.replace("%s", URLEncoder.encode(s, "UTF-8").replace("+", "%20"))
    }
}
