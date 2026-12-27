package app.rago.browser

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import app.rago.browser.databinding.ActivityPlayerBinding

/**
 * Media player for sniffed streams and downloaded/torrent files.
 * TextureView + MediaPlayer with aspect-fit transform, speed cycling,
 * PiP (API 26+) and download handoff. (Soul's PlayerActivity equivalent.)
 */
class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var playing = false
    private var videoW = 0
    private var videoH = 0
    private var speedIndex = 0
    private val speeds = listOf(1f, 1.25f, 1.5f, 2f, 0.5f)
    private var url: String = ""
    private var local: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        url = intent.getStringExtra(EXTRA_URL).orEmpty()
        local = intent.getBooleanExtra(EXTRA_LOCAL, false)
        val title = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "Player" }
        binding.playerTitle.text = title

        binding.playerDownloadBtn.visibility = if (local) View.GONE else View.VISIBLE
        binding.playerDownloadBtn.setOnClickListener {
            if (url.isNotBlank()) DownloadEngine.enqueue(this, RagoDb.get(this), url)
        }
        binding.playPauseBtn.setOnClickListener { togglePlay() }
        binding.speedBtn.setOnClickListener { cycleSpeed() }
        binding.pipBtn.setOnClickListener { enterPip() }
        binding.playerSurface.setOnClickListener { togglePlay() }

        binding.playerSurface.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                surface = Surface(st)
                initPlayer()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                applyFitMatrix()
            }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                releasePlayer()
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) { }
        }

        if (url.isBlank()) binding.playerStatus.text = "No media URL given"
    }

    private fun initPlayer() {
        if (player != null || url.isBlank()) return
        try {
            val mp = MediaPlayer()
            if (local && url.startsWith("content://")) mp.setDataSource(this, Uri.parse(url))
            else mp.setDataSource(url)
            mp.setSurface(surface)
            mp.setOnPreparedListener {
                prepared = true
                videoW = it.videoWidth; videoH = it.videoHeight
                applyFitMatrix()
                it.start()
                playing = true
                updatePlayButton()
                binding.playerStatus.text = "Playing · ${if (videoW > 0) "${videoW}×$videoH" else "audio"}"
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            mp.setOnVideoSizeChangedListener { _, w, h ->
                videoW = w; videoH = h
                applyFitMatrix()
            }
            mp.setOnCompletionListener {
                playing = false
                updatePlayButton()
                binding.playerStatus.text = "Ended — tap play to replay"
            }
            mp.setOnErrorListener { _, what, extra ->
                binding.playerStatus.text = "Playback error ($what/$extra) — this stream may need a browser or a download"
                Toast.makeText(this, "This media can't play inline — try Download", Toast.LENGTH_LONG).show()
                true
            }
            mp.prepareAsync()
            player = mp
        } catch (e: Exception) {
            binding.playerStatus.text = "Couldn't open media: ${e.message}"
        }
    }

    private fun applyFitMatrix() {
        val tv = binding.playerSurface
        if (videoW <= 0 || videoH <= 0 || tv.width <= 0 || tv.height <= 0) {
            tv.post { applyFitMatrix() }
            return
        }
        val sx = tv.width.toFloat() / videoW
        val sy = tv.height.toFloat() / videoH
        val m = Matrix()
        val cx = tv.width / 2f; val cy = tv.height / 2f
        if (sx < sy) {
            val scaleY = videoH * sx / tv.height
            m.setScale(1f, scaleY.toFloat(), cx, cy)
        } else {
            val scaleX = videoW * sy / tv.width
            m.setScale(scaleX.toFloat(), 1f, cx, cy)
        }
        tv.setTransform(m)
    }

    private fun togglePlay() {
        val mp = player ?: return
        if (!prepared) return
        try {
            if (playing) {
                mp.pause(); playing = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                mp.start(); playing = true
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            updatePlayButton()
        } catch (_: Exception) { }
    }

    private fun updatePlayButton() {
        binding.playPauseBtn.text = if (playing) "⏸ Pause" else "▶ Play"
    }

    private fun cycleSpeed() {
        speedIndex = (speedIndex + 1) % speeds.size
        val s = speeds[speedIndex]
        binding.speedBtn.text = "Speed ${s}×"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try { player?.playbackParams = PlaybackParams().setSpeed(s) } catch (_: Exception) { }
        }
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                enterPictureInPictureMode(PictureInPictureParams.Builder().build())
            } catch (e: Exception) {
                Toast.makeText(this, "PiP unavailable: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, "Picture-in-picture needs Android 8+", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode && !playing && prepared) togglePlay()
    }

    override fun onPause() {
        super.onPause()
        if ((Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isInPictureInPictureMode) && playing) {
            try { player?.pause() } catch (_: Exception) { }
            playing = false
            updatePlayButton()
        }
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }

    private fun releasePlayer() {
        try { player?.stop() } catch (_: Exception) { }
        try { player?.release() } catch (_: Exception) { }
        player = null
        prepared = false
        playing = false
        try { surface?.release() } catch (_: Exception) { }
        surface = null
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_LOCAL = "local"
    }
}
