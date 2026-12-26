package com.swiftweb.browser.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.swiftweb.browser.data.AdBlocker
import com.swiftweb.browser.data.Prefs
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Downloads user-configured filter lists in the background and applies them. */
object FilterSync {

    private const val MAX_BYTES = 5 * 1024 * 1024

    fun refresh(context: Context, urls: List<String>, done: (String) -> Unit) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            val combined = StringBuilder()
            var ok = 0
            var failed = 0
            for (url in urls) {
                if (!(url.startsWith("https://") || url.startsWith("http://"))) {
                    failed++
                    continue
                }
                try {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 15_000
                    conn.instanceFollowRedirects = true
                    val body = conn.inputStream.use { readCapped(it) }
                    combined.append(body).append('\n')
                    ok++
                } catch (e: Exception) {
                    failed++
                }
            }

            if (ok > 0) {
                val text = combined.toString()
                Prefs(app).filterCache = text
                AdBlocker.load(text)
            }
            val message = app.getString(com.swiftweb.browser.R.string.filters_ok, ok) +
                if (failed > 0) "; " + app.getString(com.swiftweb.browser.R.string.filters_failed, failed) else ""
            main.post { done(message) }
        }.start()
    }

    private fun readCapped(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) throw IOException("filter list too large")
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
