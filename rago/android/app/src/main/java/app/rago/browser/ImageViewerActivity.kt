package app.rago.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import app.rago.browser.databinding.ActivityImageViewerBinding
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Image viewer + light editor (Soul's image tooling): brightness/contrast,
 * warm (sepia) filter, rotate, save edited copy to app Downloads.
 * Loads http(s) URLs, content:// URIs and local file paths.
 */
class ImageViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityImageViewerBinding
    private var base: Bitmap? = null
    private var sepia = false
    private val io = Executors.newCachedThreadPool { r -> Thread(r, "rago-img-io").apply { isDaemon = true } }
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityImageViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        binding.imgTitle.text = url.substringAfterLast('/').substringBefore('?').ifBlank { "Image" }
        loadImage(url)

        binding.imgBright.setOnSeekBarChangeListener(seekListener { render() })
        binding.imgContrast.setOnSeekBarChangeListener(seekListener { render() })
        binding.imgRotateBtn.setOnClickListener { rotateBase() }
        binding.imgSepiaBtn.setOnClickListener {
            sepia = !sepia
            binding.imgSepiaBtn.text = if (sepia) "Warm filter ✓" else "Warm filter"
            render()
        }
        binding.imgResetBtn.setOnClickListener {
            sepia = false
            binding.imgSepiaBtn.text = "Warm filter"
            binding.imgBright.progress = 100
            binding.imgContrast.progress = 100
            render()
        }
        binding.imgSaveBtn.setOnClickListener { saveEdited() }
    }

    private fun loadImage(url: String) {
        if (url.isBlank()) { binding.imgTitle.text = "No image URL"; return }
        binding.imgTitle.text = "Loading…"
        io.execute {
            val bmp = try {
                val stream: InputStream? = when {
                    url.startsWith("content://") -> contentResolver.openInputStream(Uri.parse(url))
                    url.startsWith("file://") -> FileInputStream(url.removePrefix("file://"))
                    url.startsWith("/") -> FileInputStream(File(url))
                    else -> {
                        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 15000; readTimeout = 30000
                            instanceFollowRedirects = true
                            setRequestProperty("User-Agent", "RAGO-Android")
                        }
                        conn.inputStream
                    }
                }
                stream?.use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) { null }
            mainHandler.post {
                if (bmp == null) {
                    binding.imgTitle.text = "Couldn't load this image"
                } else {
                    base = bmp
                    binding.imgTitle.text = "Image · ${bmp.width}×${bmp.height}"
                    render()
                }
            }
        }
    }

    private fun seekListener(onChange: () -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onChange()
        }
        override fun onStartTrackingTouch(sb: SeekBar?) { }
        override fun onStopTrackingTouch(sb: SeekBar?) { }
    }

    private fun render() {
        val src = base ?: return
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(buildMatrix())
        canvas.drawBitmap(src, 0f, 0f, paint)
        binding.imgView.setImageBitmap(out)
    }

    private fun buildMatrix(): ColorMatrix {
        val b = binding.imgBright.progress / 100f
        val c = binding.imgContrast.progress / 100f
        val m = ColorMatrix()
        if (sepia) {
            m.set(floatArrayOf(
                0.393f, 0.769f, 0.189f, 0f, 0f,
                0.349f, 0.686f, 0.168f, 0f, 0f,
                0.272f, 0.534f, 0.131f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            ))
        }
        val offset = (1f - c) * 127.5f + (b - 1f) * 255f
        val bc = ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, offset,
            0f, c, 0f, 0f, offset,
            0f, 0f, c, 0f, offset,
            0f, 0f, 0f, 1f, 0f
        ))
        m.postConcat(bc)
        return m
    }

    private fun rotateBase() {
        val src = base ?: return
        val m = Matrix().apply { postRotate(90f) }
        base = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        render()
    }

    private fun saveEdited() {
        val src = base ?: run {
            Toast.makeText(this, "Nothing loaded yet", Toast.LENGTH_SHORT).show()
            return
        }
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(buildMatrix())
        canvas.drawBitmap(src, 0f, 0f, paint)
        io.execute {
            try {
                val dir = getExternalFilesDir("Download") ?: filesDir
                val file = File(dir, "rago-image-${System.currentTimeMillis()}.png")
                file.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                mainHandler.post { Toast.makeText(this, "Saved ${file.name}", Toast.LENGTH_LONG).show() }
            } catch (e: Exception) {
                mainHandler.post { Toast.makeText(this, "Save failed: ${e.message}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    companion object {
        const val EXTRA_URL = "url"
    }
}
