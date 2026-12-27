package app.rago.browser

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Foreground data-sync service shell (Soul's MainDownSvc pattern:
 * a Service while downloading, optionally a JobService on newer APIs).
 * DownloadManager already shows system notifications; this service owns
 * retry/resume policy and the torrent streaming bridge.
 */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}
