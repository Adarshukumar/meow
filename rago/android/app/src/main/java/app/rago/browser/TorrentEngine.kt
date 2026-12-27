package app.rago.browser

import android.content.Context
import org.frostwire.jlibtorrent.SessionManager
import java.io.File

/**
 * Torrent streaming/downloads via FrostWire's jlibtorrent (the same native
 * engine family Soul ships: libjlibtorrent-1.2.x.so). This file is the one
 * place that touches the libtorrent API — SessionManager's high-level
 * download() with a DownloadListener — so the rest of the app (UI in
 * TorrentActivity, playback in PlayerActivity) stays engine-agnostic.
 *
 * Flow mirrors the web build: magnet → metadata + pieces stream into the
 * app's torrent directory → finished files play in PlayerActivity or save
 * from the Downloads list.
 */
object TorrentEngine {

    @Volatile
    var lastStatus: String = "Idle"
        private set

    private var manager: SessionManager? = null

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

    /** Start (or resume) a magnet download. [onUpdate] fires on the UI thread. */
    fun startMagnet(context: Context, magnet: String, onUpdate: (String) -> Unit) {
        val uri = magnet.trim()
        if (!uri.startsWith("magnet:?")) {
            onUpdate("That doesn't look like a magnet link")
            return
        }
        val dir = downloadDir(context)
        val listener = object : SessionManager.DownloadListener {
            override fun onTorrentChange(data: SessionManager.TorrentChangeData) {
                val msg = "Torrent: $data"
                lastStatus = msg
                onUpdate(msg)
            }

            override fun onDataDownloaded(data: SessionManager.DataDownloadData) {
                val msg = "Downloading… $data"
                lastStatus = msg
                onUpdate(msg)
            }

            override fun onDownloadComplete(data: SessionManager.DownloadData) {
                val msg = "Complete: $data"
                lastStatus = msg
                onUpdate(msg)
            }
        }
        try {
            session().download(uri, dir, listener)
            lastStatus = "Fetching metadata & peers…"
            onUpdate(lastStatus)
        } catch (e: Exception) {
            val msg = "Couldn't start torrent: ${e.message}"
            lastStatus = msg
            onUpdate(msg)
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
}
