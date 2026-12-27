package app.rago.browser

import android.content.Context
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.TorrentInfo
import java.io.File
import java.util.concurrent.Executors

/**
 * Torrent streaming/downloads via FrostWire's jlibtorrent 2.1.x
 * (com.frostwire:jlibtorrent from dl.frostwire.com/maven — the same
 * native engine family Soul ships, newer libtorrent 2.x core).
 *
 * The 1.2.x high-level DownloadListener API was removed upstream in 2.x,
 * so this engine drives SessionManager directly:
 *   fetchMagnet(metadata) → TorrentInfo → download(dir) → poll TorrentStatus.
 * Pieces stream into the app's torrent directory while downloading;
 * finished files play in PlayerActivity or save from the Downloads list.
 */
object TorrentEngine {

    @Volatile
    var lastStatus: String = "Idle"
        private set

    private var manager: SessionManager? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "rago-torrent").apply { isDaemon = true } }

    fun downloadDir(context: Context): File {
        val base = context.getExternalFilesDir("torrent") ?: File(context.filesDir, "torrent")
        if (!base.exists()) base.mkdirs()
        return base
    }

    private fun session(): SessionManager {
        manager?.let { return it }
        val m = SessionManager()
        try { m.start() } catch (_: Exception) { }
        manager = m
        return m
    }

    /** Start (or resume) a magnet download. [onUpdate] fires with status text. */
    fun startMagnet(context: Context, magnet: String, onUpdate: (String) -> Unit) {
        val uri = magnet.trim()
        if (!uri.startsWith("magnet:?")) {
            onUpdate("That doesn't look like a magnet link")
            return
        }
        val dir = downloadDir(context)
        io.execute {
            try {
                val sm = session()
                lastStatus = "Fetching metadata…"
                onUpdate(lastStatus)
                val bytes = sm.fetchMagnet(uri, 120, dir)
                val ti = TorrentInfo(bytes)
                lastStatus = "Metadata received — connecting to peers…"
                onUpdate(lastStatus)
                sm.download(ti, dir)
                var ticks = 0
                while (true) {
                    val msg = try {
                        val handle = sm.find(ti)
                        if (handle == null) {
                            "Waiting for torrent session…"
                        } else {
                            val st = handle.status()
                            val pct = (st.progress() * 100).toInt()
                            when {
                                st.progress() >= 1f -> "Complete ✓ ${st.name()}"
                                st.progress() <= 0f -> "Connecting to peers · ${formatRate(st.downloadRate())}"
                                else -> "Downloading $pct% · ${formatRate(st.downloadRate())} · ${formatSize(st.totalDownload())} received"
                            }
                        }
                    } catch (_: Exception) {
                        "Waiting for torrent session…"
                    }
                    lastStatus = msg
                    onUpdate(msg)
                    if (msg.startsWith("Complete")) break
                    if (++ticks > 1800) {
                        onUpdate("Still running — files stream into the torrent folder")
                        break
                    }
                    Thread.sleep(2000)
                }
            } catch (e: Exception) {
                val msg = "Torrent error: ${e.message ?: "unknown"}"
                lastStatus = msg
                onUpdate(msg)
            }
        }
    }

    /** Files currently in the torrent directory (what PlayerActivity can play). */
    fun listFiles(context: Context): List<File> {
        val dir = downloadDir(context)
        return dir.walkTopDown().filter { it.isFile }.sortedBy { it.name }.toList()
    }

    fun stop() {
        try { manager?.stop() } catch (_: Exception) { }
        manager = null
        lastStatus = "Stopped"
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var v = bytes.toDouble(); var i = 0
        while (v >= 1024 && i < 3) { v /= 1024; i++ }
        return "${if (v >= 10 || i == 0) v.toInt().toString() else String.format("%.1f", v)} ${units[i]}"
    }

    private fun formatRate(bytesPerSec: Int): String = "${formatSize(bytesPerSec.toLong())}/s"
}
