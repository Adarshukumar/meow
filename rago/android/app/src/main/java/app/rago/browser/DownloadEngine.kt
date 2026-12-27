package app.rago.browser

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * Download dispatch — Soul's MainDownSvc front door (DialogDownUrl routing:
 * direct files → engine, sniffed media → prompt, magnets → torrent).
 * Actual transfers run in Android's DownloadManager (survives UI death,
 * shows system notifications); RagoDb keeps the user's library records.
 */
object DownloadEngine {

    fun guessName(url: String, contentDisposition: String?, mimeType: String?): String {
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
        return guessed.ifBlank { "download" }
    }

    /**
     * Enqueue [url] into public Downloads with the page's UA + cookies
     * (many CDNs reject cookieless requests). Returns the manager id.
     */
    fun enqueue(context: Context, db: RagoDb, url: String, name: String? = null,
                userAgent: String? = null, contentDisposition: String? = null, mimeType: String? = null): Long {
        val fileName = name?.takeIf { it.isNotBlank() } ?: guessName(url, contentDisposition, mimeType)
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName)
            .setDescription(url)
            .setMimeType(mimeType)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
        userAgent?.let { req.addRequestHeader("User-Agent", it) }
        CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val id = dm.enqueue(req)
        db.recordDownload(id, fileName, url, mimeType ?: "")
        Toast.makeText(context, "Downloading $fileName", Toast.LENGTH_SHORT).show()
        return id
    }

    fun statusOf(context: Context, managerId: Long): Int {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val q = DownloadManager.Query().setFilterById(managerId)
        dm.query(q).use { c ->
            if (c.moveToFirst()) return c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        }
        return -1
    }

    /** Open a finished download with the system viewer for its type. */
    fun open(context: Context, entry: DownloadEntry): Boolean {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = dm.getUriForDownloadedFile(entry.id) ?: run {
            // Record exists but the transfer is gone (cleared storage etc.)
            val path = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                entry.name
            )
            if (path.exists()) try {
                FileProvider.getUriForFile(context, "${context.packageName}.files", path)
            } catch (_: Exception) { null } else null
        } ?: return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, entry.mime.ifBlank { context.contentResolver.getType(uri) ?: "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try { context.startActivity(intent); true } catch (_: Exception) { false }
    }

    fun remove(context: Context, db: RagoDb, entry: DownloadEntry) {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.remove(entry.id)
        db.deleteDownload(entry.id)
    }
}
