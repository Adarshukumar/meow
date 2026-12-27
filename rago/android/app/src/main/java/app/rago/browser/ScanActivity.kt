package app.rago.browser

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * QR/barcode + OCR scanner (Soul's BarcodeActivity equivalent).
 * Web release uses jsQR + Tesseract.js; Android wires ML Kit here:
 *  - BarcodeScanning.getClient() for QR/barcode
 *  - TextRecognition.getClient(KoreanTextRecognizerOptions...) per OCR language
 * Camera frames are processed on-device only.
 */
class ScanActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        } else {
            startCamera()
        }
    }

    private fun startCamera() {
        // Seam: CameraX PreviewView + ML Kit analyzer loop.
        Toast.makeText(this, "Camera ready — ML Kit wired in the full build", Toast.LENGTH_SHORT).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCamera()
            else { Toast.makeText(this, "Camera permission denied", Toast.LENGTH_SHORT).show(); finish() }
        }
    }

    private fun openResult(text: String) {
        // Auto-open valid links like the web build (Settings → QR).
        if (text.startsWith("http://") || text.startsWith("https://")) {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(text)))
        }
    }

    companion object { private const val REQ_CAMERA = 42 }
}
