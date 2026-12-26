package com.swiftweb.browser.util

import com.swiftweb.browser.data.Bookmark

/** Reads and writes the common Netscape bookmark HTML format used by most browsers. */
object BookmarkIO {

    private val LINK = Regex(
        """<A\s+[^>]*HREF="([^"]+)"[^>]*>(.*?)</A>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val TAGS = Regex("<[^>]+>")

    fun toNetscapeHtml(items: List<Bookmark>): String = buildString {
        append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
        append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
        append("<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
        for (b in items) {
            append("    <DT><A HREF=\"").append(escape(b.url))
                .append("\" ADD_DATE=\"").append(b.createdAt / 1000).append("\">")
                .append(escape(b.title)).append("</A>\n")
        }
        append("</DL><p>\n")
    }

    /** Returns (url, title) pairs for every http(s) link in [html]. */
    fun parse(html: String): List<Pair<String, String>> =
        LINK.findAll(html)
            .map { unescape(it.groupValues[1]) to unescape(TAGS.replace(it.groupValues[2], "").trim()) }
            .filter { it.first.startsWith("http://") || it.first.startsWith("https://") }
            .toList()

    private fun escape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun unescape(s: String): String = s
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
}
