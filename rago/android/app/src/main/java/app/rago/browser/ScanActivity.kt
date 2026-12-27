package app.rago.browser

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import app.rago.browser.databinding.ActivityScanBinding
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * QR/barcode scanner + OCR (Soul's BarcodeActivity equivalent), on-device:
 * CameraX preview + ML Kit barcode analyzer for live codes; ML Kit text
 * recognition for OCR. Also processes picked images. Results can be
 * opened, copied or read aloud.
 */
class ScanActivity : AppCompatActivity() {

    private lateinit var binding: ActivityScanBinding
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var cameraProvider: ProcessCameraProvider? = null
    private var tts: TtsEngine? = null
    @Volatile private var lastResult: String = ""
    private var pickMode: String = "qr" // "qr" | "ocr"

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera()
        else {
            binding.scanFrameHint.text = "Camera permission denied — image picking still works"
            Toast.makeText(this, "Camera permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    private val imageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) processImage(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScanBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.scanStartBtn.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                startCamera()
            } else {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
        binding.scanStopBtn.setOnClickListener { stopCamera() }
        binding.scanPickBtn.setOnClickListener { pickMode = "qr"; imageLauncher.launch("image/*") }
        binding.ocrPickBtn.setOnClickListener { pickMode = "ocr"; imageLauncher.launch("image/*") }

        binding.scanOpenBtn.setOnClickListener {
            val text = binding.scanResult.text?.toString()?.trim().orEmpty()
            if (text.isEmpty()) { Toast.makeText(this, "Nothing to open yet", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RagoLinks.normalize(text))))
            } catch (_: Exception) {
                Toast.makeText(this, "No app can open that", Toast.LENGTH_SHORT).show()
            }
        }
        binding.scanCopyBtn.setOnClickListener {
            val text = binding.scanResult.text?.toString().orEmpty()
            if (text.isBlank()) return@setOnClickListener
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("rago-scan", text))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        }
        binding.scanTtsBtn.setOnClickListener {
            val text = binding.scanResult.text?.toString()?.trim().orEmpty()
            if (text.isBlank()) { Toast.makeText(this, "Nothing to read yet", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            val engine = tts ?: TtsEngine(this).also { tts = it }
            engine.speak(text)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                provider.unbindAll()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(binding.scanPreview.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                val scanner = BarcodeScanning.getClient()
                analysis.setAnalyzer(cameraExecutor) { proxy ->
                    val mediaImage = proxy.image
                    if (mediaImage == null) {
                        proxy.close()
                        return@setAnalyzer
                    }
                    val input = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
                    scanner.process(input)
                        .addOnSuccessListener { codes ->
                            codes.firstOrNull()?.rawValue?.let { showResult(it) }
                        }
                        .addOnCompleteListener { proxy.close() }
                }
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                binding.scanFrameHint.text = "Scanning… point at a code"
            } catch (e: Exception) {
                binding.scanFrameHint.text = "Camera unavailable on this device"
                Toast.makeText(this, "Camera start failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCamera() {
        try { cameraProvider?.unbindAll() } catch (_: Exception) { }
        binding.scanFrameHint.text = "Point at a code"
    }

    private fun processImage(uri: Uri) {
        Thread {
            val bmp = decodeSampled(uri) ?: run {
                runOnUiThread { Toast.makeText(this, "Couldn't read that image", Toast.LENGTH_SHORT).show() }
                return@Thread
            }
            val input = InputImage.fromBitmap(bmp, 0)
            if (pickMode == "ocr") {
                val ocr = TextRecognition.getClient(TextRecognizerOptions.Builder().build())
                ocr.process(input)
                    .addOnSuccessListener { result ->
                        val text = result.text.trim()
                        if (text.isEmpty()) runOnUiThread { Toast.makeText(this, "No text found in that image", Toast.LENGTH_SHORT).show() }
                        else showResult(text)
                    }
                    .addOnFailureListener { e ->
                        runOnUiThread { Toast.makeText(this, "OCR failed: ${e.message}", Toast.LENGTH_SHORT).show() }
                    }
            } else {
                BarcodeScanning.getClient().process(input)
                    .addOnSuccessListener { codes ->
                        val raw = codes.firstOrNull()?.rawValue
                        if (raw.isNullOrBlank()) {
                            runOnUiThread { Toast.makeText(this, "No QR/barcode found in that image", Toast.LENGTH_SHORT).show() }
                        } else showResult(raw)
                    }
                    .addOnFailureListener { e ->
                        runOnUiThread { Toast.makeText(this, "Scan failed: ${e.message}", Toast.LENGTH_SHORT).show() }
                    }
            }
        }.start()
    }

    private fun decodeSampled(uri: Uri): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (opts.outWidth / sample > 1600 || opts.outHeight / sample > 1600) sample *= 2
        val real = BitmapFactory.Options().apply { inSampleSize = sample }
        return contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, real) }
    }

    private fun showResult(text: String) {
        if (text == lastResult) return
        lastResult = text
        runOnUiThread {
            binding.scanResult.setText(text)
            binding.scanFrameHint.text = "Code detected ✓"
        }
    }

    override fun onDestroy() {
        stopCamera()
        cameraExecutor.shutdownNow()
        tts?.shutdown()
        super.onDestroy()
    }
}
