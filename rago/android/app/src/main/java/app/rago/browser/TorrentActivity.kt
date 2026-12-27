package app.rago.browser

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ActivityTorrentBinding
import app.rago.browser.databinding.ItemSimpleBinding
import java.io.File

/** Torrent page — magnet input, live status, downloaded/streaming files. */
class TorrentActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTorrentBinding
    private val handler = Handler(Looper.getMainLooper())
    private var files: List<File> = emptyList()
    private val poller = object : Runnable {
        override fun run() {
            refreshFiles()
            handler.postDelayed(this, 4000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTorrentBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.torrentList.layoutManager = LinearLayoutManager(this)

        binding.magnetGo.setOnClickListener { startFromInput() }
        binding.openDownloadsBtn.setOnClickListener {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }

        if (!RagoPrefs.bool("torrentEnabled", true)) {
            binding.torrentStatus.text = "Torrent is off — enable it in Settings → Torrent."
        } else {
            binding.torrentStatus.text = TorrentEngine.lastStatus
        }

        val magnet = intent.getStringExtra(EXTRA_MAGNET)?.trim().orEmpty()
        if (magnet.startsWith("magnet:")) {
            binding.magnetInput.setText(magnet)
            startMagnet(magnet)
        }
        refreshFiles()
    }

    override fun onResume() {
        super.onResume()
        refreshFiles()
        handler.postDelayed(poller, 4000)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(poller)
    }

    private fun startFromInput() {
        val magnet = binding.magnetInput.text.toString().trim()
        if (!magnet.startsWith("magnet:")) {
            binding.torrentStatus.text = "Paste a magnet link (magnet:?xt=…) first."
            return
        }
        startMagnet(magnet)
    }

    private fun startMagnet(magnet: String) {
        if (!RagoPrefs.bool("torrentEnabled", true)) {
            binding.torrentStatus.text = "Torrent is off — enable it in Settings → Torrent."
            return
        }
        binding.torrentStatus.text = "Connecting…"
        TorrentEngine.startMagnet(this, magnet) { msg ->
            runOnUiThread {
                binding.torrentStatus.text = msg
                refreshFiles()
            }
        }
    }

    private fun iconFor(file: File): String {
        val n = file.name.lowercase()
        return when {
            n.endsWith(".mp4") || n.endsWith(".webm") || n.endsWith(".mkv") || n.endsWith(".avi") || n.endsWith(".mov") -> "🎬"
            n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".ogg") || n.endsWith(".flac") || n.endsWith(".wav") -> "🎵"
            n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".gif") || n.endsWith(".webp") -> "🖼"
            n.endsWith(".srt") || n.endsWith(".vtt") || n.endsWith(".ass") -> "💬"
            n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z") -> "🗜"
            else -> "📦"
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var v = bytes.toDouble(); var i = 0
        while (v >= 1024 && i < 3) { v /= 1024; i++ }
        return "${if (v >= 10 || i == 0) v.toInt().toString() else String.format("%.1f", v)} ${units[i]}"
    }

    private class SimpleHolder(val bind: ItemSimpleBinding) : RecyclerView.ViewHolder(bind.root)

    private fun refreshFiles() {
        files = try { TorrentEngine.listFiles(this) } catch (_: Exception) { emptyList() }
        binding.torrentList.adapter = object : RecyclerView.Adapter<SimpleHolder>() {
            override fun getItemCount() = if (files.isEmpty()) 1 else files.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SimpleHolder {
                val b = ItemSimpleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                return SimpleHolder(b)
            }
            override fun onBindViewHolder(holder: SimpleHolder, position: Int) {
                val b = holder.bind
                if (files.isEmpty()) {
                    b.rowIcon.text = "🧲"
                    b.rowTitle.text = "Nothing here yet"
                    b.rowSub.text = "Add a magnet above — streamed pieces appear as they arrive."
                    b.rowAction.text = ""
                    b.root.setOnClickListener { }
                    return
                }
                val file = files[position]
                b.rowIcon.text = iconFor(file)
                b.rowTitle.text = file.name
                b.rowSub.text = formatSize(file.length())
                b.rowAction.text = "›"
                b.root.setOnClickListener { openFile(file) }
            }
        }
    }

    private fun openFile(file: File) {
        val name = file.name.lowercase()
        val isVideo = name.endsWith(".mp4") || name.endsWith(".webm") || name.endsWith(".mkv") ||
            name.endsWith(".avi") || name.endsWith(".mov") || name.endsWith(".mp3") ||
            name.endsWith(".m4a") || name.endsWith(".ogg") || name.endsWith(".flac")
        val isImage = name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") ||
            name.endsWith(".gif") || name.endsWith(".webp")
        when {
            isVideo -> startActivity(Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_URL, file.absolutePath)
                .putExtra(PlayerActivity.EXTRA_TITLE, file.name)
                .putExtra(PlayerActivity.EXTRA_LOCAL, true))
            isImage -> startActivity(Intent(this, ImageViewerActivity::class.java)
                .putExtra(ImageViewerActivity.EXTRA_URL, file.absolutePath))
            else -> {
                try {
                    val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                    binding.torrentStatus.text = "No app can open ${file.name}"
                }
            }
        }
    }

    companion object {
        const val EXTRA_MAGNET = "magnet"
    }
}
