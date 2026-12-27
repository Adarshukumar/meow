package app.rago.browser

import android.graphics.Bitmap
import android.webkit.WebView
import java.util.UUID

/**
 * Live tab state — the Android twin of the web build's Tabs manager.
 * Lives in a process-wide object so TabSwitcherActivity (and future
 * panels) can act on tabs owned by MainActivity's FrameLayout.
 * Secret tabs exist only in memory here and are never persisted.
 */
class TabState(
    val id: String = UUID.randomUUID().toString().take(8),
    var url: String = "",
    var title: String = "New tab",
    val secret: Boolean = false,
    var pinned: Boolean = false,
    val webView: WebView,
    val media: MutableList<MediaItem> = mutableListOf(),
    var thumb: Bitmap? = null
) {
    val host: String get() = AdBlock.hostOf(url) ?: ""
}

data class TabInfo(
    val id: String,
    val title: String,
    val url: String,
    val host: String,
    val secret: Boolean,
    val pinned: Boolean,
    val thumb: Bitmap?
)

object TabSession {

    interface Host {
        fun activateTab(id: String)
        fun closeTabById(id: String)
        fun createTab(secret: Boolean, url: String = "")
        fun closeAllTabs()
    }

    val tabs: MutableList<TabState> = mutableListOf()
    var activeId: String? = null
    var host: Host? = null

    fun active(): TabState? = tabs.firstOrNull { it.id == activeId }
        ?: tabs.firstOrNull { it.pinned }
        ?: tabs.firstOrNull()

    fun snapshot(): List<TabInfo> = tabs.map {
        TabInfo(it.id, it.title, it.url, it.host, it.secret, it.pinned, it.thumb)
    }

    fun find(id: String): TabState? = tabs.firstOrNull { it.id == id }

    fun reset() {
        tabs.clear()
        activeId = null
        host = null
    }
}
