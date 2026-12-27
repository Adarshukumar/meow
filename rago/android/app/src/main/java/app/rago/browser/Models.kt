package app.rago.browser

/** Shared data models — mirror the web release's IndexedDB records. */

data class Bookmark(
    val id: Long = 0,
    var name: String,
    var url: String,
    var folderId: Long = 0,
    var ts: Long = System.currentTimeMillis()
)

data class Folder(val id: Long = 0, var name: String)

data class HistoryEntry(
    val id: Long = 0,
    var url: String,
    var title: String,
    var ts: Long = System.currentTimeMillis()
)

data class PasswordEntry(
    val id: Long = 0,
    var host: String,
    var user: String,
    var pass: String,
    var ts: Long = System.currentTimeMillis()
)

data class ScriptEntry(
    val id: Long = 0,
    var name: String = "Untitled script",
    var code: String = "",
    var enabled: Boolean = true,
    var ts: Long = System.currentTimeMillis()
) {
    val meta: ScriptMeta by lazy { ScriptMeta.parse(code) }
}

data class DownloadEntry(
    val id: Long,               // DownloadManager id
    var name: String,
    var url: String,
    var mime: String = "",
    var status: Int = 0,        // DownloadManager STATUS_* (-1 = unknown/local)
    var ts: Long = System.currentTimeMillis()
)

enum class MediaKind { VIDEO, AUDIO, IMAGE }

/** One sniffed media item (video sniffer result row). */
data class MediaItem(val kind: MediaKind, val url: String, val name: String) {
    companion object {
        fun of(url: String, hint: String? = null): MediaItem {
            val path = url.substringBefore('?').lowercase()
            val kind = when {
                path.endsWith(".mp3") || path.endsWith(".m4a") || path.endsWith(".ogg") ||
                    path.endsWith(".wav") || path.endsWith(".opus") || path.endsWith(".aac") -> MediaKind.AUDIO
                path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") ||
                    path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".avif") ||
                    path.endsWith(".bmp") || path.endsWith(".svg") -> MediaKind.IMAGE
                else -> MediaKind.VIDEO
            }
            val name = hint?.takeIf { it.isNotBlank() } ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "media" }
            return MediaItem(kind, url, name)
        }
    }
}

/** Parsed ==UserScript== metadata block. */
data class ScriptMeta(
    var name: String = "Untitled script",
    var version: String = "1",
    val match: MutableList<String> = mutableListOf(),
    val include: MutableList<String> = mutableListOf(),
    var runAt: String = "document-end"
) {
    fun matches(url: String): Boolean {
        val pats = match + include
        if (pats.isEmpty()) return true
        return pats.any { ScriptEngine.globToRegex(it).matches(url) }
    }

    companion object {
        fun parse(code: String): ScriptMeta {
            val meta = ScriptMeta()
            val block = Regex("// ==UserScript==([\\s\\S]*?)// ==/UserScript==").find(code)?.groupValues?.get(1) ?: return meta
            block.lineSequence().forEach { line ->
                val m = Regex("@(\\S+)\\s+(.+)").find(line.trim()) ?: return@forEach
                val (k, v) = m.destructured
                when (k) {
                    "name" -> meta.name = v.trim()
                    "version" -> meta.version = v.trim()
                    "match" -> meta.match.add(v.trim())
                    "include" -> meta.include.add(v.trim())
                    "run-at" -> meta.runAt = v.trim()
                }
            }
            return meta
        }
    }
}
