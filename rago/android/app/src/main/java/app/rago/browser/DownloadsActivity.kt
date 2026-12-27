package app.rago.browser

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ItemSimpleBinding

/** Downloads library — RagoDb records enriched with live DownloadManager status. */
class DownloadsActivity : AppCompatActivity() {

    private val db: RagoDb by lazy { RagoDb.get(this) }
    private lateinit var list: RecyclerView
    private val dm: DownloadManager by lazy { getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0B0F19.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(36, 36, 36, 20)
        }
        header.addView(TextView(this).apply {
            text = "‹"; textSize = 26f; setTextColor(0xFFEEF2FF.toInt()); setPadding(20, 0, 30, 0)
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text = "Downloads"; textSize = 20f; setTextColor(0xFFEEF2FF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        header.addView(android.view.View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        header.addView(TextView(this).apply {
            text = "↻ Refresh"; textSize = 12.5f; setTextColor(0xFFEEF2FF.toInt())
            background = getDrawable(R.drawable.chip_bg); setPadding(30, 16, 30, 16)
            isClickable = true
            setOnClickListener { render() }
        })
        header.addView(TextView(this).apply {
            text = "Clear records"; textSize = 12.5f; setTextColor(0xFFFB7185.toInt())
            background = getDrawable(R.drawable.chip_bg); setPadding(30, 16, 30, 16)
            val lp = LinearLayout.LayoutParams(-2, -2); lp.marginStart = 16; layoutParams = lp
            isClickable = true
            setOnClickListener {
                AlertDialog.Builder(this@DownloadsActivity)
                    .setTitle("Clear download records?")
                    .setMessage("Files already saved stay in Downloads. Only RAGO's list is cleared.")
                    .setPositiveButton("Clear") { _, _ -> db.clearDownloads(); render() }
                    .setNegativeButton("Cancel", null).show()
            }
        })
        root.addView(header)

        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@DownloadsActivity)
            layoutParams = LinearLayout.LayoutParams(-1, -1)
        }
        root.addView(list)
        setContentView(root)
        render()
    }

    private fun iconFor(entry: DownloadEntry): String {
        val name = entry.name.lowercase()
        return when {
            name.endsWith(".mp4") || name.endsWith(".webm") || name.endsWith(".mkv") || name.endsWith(".mov") -> "🎬"
            name.endsWith(".mp3") || name.endsWith(".m4a") || name.endsWith(".ogg") || name.endsWith(".wav") -> "🎵"
            name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".gif") || name.endsWith(".webp") -> "🖼"
            name.endsWith(".pdf") -> "📕"
            name.endsWith(".zip") || name.endsWith(".cbz") -> "🗜"
            name.endsWith(".epub") -> "📖"
            else -> "📦"
        }
    }

    private fun statusText(entry: DownloadEntry): String {
        val q = DownloadManager.Query().setFilterById(entry.id)
        return try {
            dm.query(q).use { c ->
                if (!c.moveToFirst()) return "Record only (transfer cleared)"
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> "Done · ${formatSize(done)}"
                    DownloadManager.STATUS_RUNNING -> if (total > 0) "Downloading ${formatSize(done)} / ${formatSize(total)}" else "Downloading ${formatSize(done)}"
                    DownloadManager.STATUS_PAUSED -> "Paused · ${formatSize(done)}"
                    DownloadManager.STATUS_PENDING -> "Queued…"
                    DownloadManager.STATUS_FAILED -> "Failed — tap for Retry"
                    else -> "Unknown status"
                }
            }
        } catch (_: Exception) { "Record only" }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var v = bytes.toDouble(); var i = 0
        while (v >= 1024 && i < 3) { v /= 1024; i++ }
        return "${if (v >= 10 || i == 0) v.toInt().toString() else String.format("%.1f", v)} ${units[i]}"
    }

    private class SimpleHolder(val bind: ItemSimpleBinding) : RecyclerView.ViewHolder(bind.root)

    private fun render() {
        val items = db.downloads()
        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = if (items.isEmpty()) 1 else items.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val b = ItemSimpleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                return SimpleHolder(b)
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val b = (holder as SimpleHolder).bind
                if (items.isEmpty()) {
                    b.rowIcon.text = "⬇"
                    b.rowTitle.text = "No downloads yet"
                    b.rowSub.text = "Files from pages and torrents land here."
                    b.rowAction.text = ""
                    b.root.setOnClickListener { }
                    return
                }
                val entry = items[position].copy(status = 0)
                b.rowIcon.text = iconFor(entry)
                b.rowTitle.text = entry.name
                b.rowSub.text = statusText(entry)
                b.rowAction.text = "›"
                b.root.setOnClickListener { showEntryActions(entry) }
            }
        }
    }

    private fun showEntryActions(entry: DownloadEntry) {
        val options = listOf("Open file", "Play / view", "Retry download", "Share", "Remove record")
        AlertDialog.Builder(this)
            .setTitle(entry.name)
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> if (!DownloadEngine.open(this, entry)) Toast.makeText(this, "File not found (was it cleared?)", Toast.LENGTH_SHORT).show()
                    1 -> openInternal(entry)
                    2 -> DownloadEngine.enqueue(this, db, entry.url, entry.name)
                    3 -> share(entry)
                    4 -> { DownloadEngine.remove(this, db, entry); render() }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun openInternal(entry: DownloadEntry) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri: Uri? = dm.getUriForDownloadedFile(entry.id)
        val name = entry.name.lowercase()
        when {
            name.endsWith(".mp4") || name.endsWith(".webm") || name.endsWith(".mkv") || name.endsWith(".mp3") || name.endsWith(".m4a") -> {
                if (uri != null) startActivity(
                    Intent(this, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_URL, uri.toString())
                        .putExtra(PlayerActivity.EXTRA_TITLE, entry.name)
                        .putExtra(PlayerActivity.EXTRA_LOCAL, true))
                else Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
            }
            name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".gif") || name.endsWith(".webp") -> {
                if (uri != null) startActivity(
                    Intent(this, ImageViewerActivity::class.java).putExtra(ImageViewerActivity.EXTRA_URL, uri.toString()))
                else Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
            }
            else -> if (!DownloadEngine.open(this, entry)) Toast.makeText(this, "No app can open this file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun share(entry: DownloadEntry) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = dm.getUriForDownloadedFile(entry.id)
        if (uri == null) { Toast.makeText(this, "File not available to share", Toast.LENGTH_SHORT).show(); return }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = entry.mime.ifBlank { contentResolver.getType(uri) ?: "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share ${entry.name}"))
    }
}
