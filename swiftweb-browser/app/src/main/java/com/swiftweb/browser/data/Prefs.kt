package com.swiftweb.browser.data

import android.content.Context
import android.content.SharedPreferences

/** All user settings, persisted in SharedPreferences. */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("swiftweb_prefs", Context.MODE_PRIVATE)

    var adblock: Boolean
        get() = sp.getBoolean("adblock", true)
        set(v) = sp.edit().putBoolean("adblock", v).apply()

    var trackerBlock: Boolean
        get() = sp.getBoolean("tracker", true)
        set(v) = sp.edit().putBoolean("tracker", v).apply()

    var popupBlock: Boolean
        get() = sp.getBoolean("popup", true)
        set(v) = sp.edit().putBoolean("popup", v).apply()

    /** When false, RTCPeerConnection is removed from pages (WebRTC off). */
    var webrtc: Boolean
        get() = sp.getBoolean("webrtc", true)
        set(v) = sp.edit().putBoolean("webrtc", v).apply()

    var noImages: Boolean
        get() = sp.getBoolean("noimages", false)
        set(v) = sp.edit().putBoolean("noimages", v).apply()

    var nightMode: Boolean
        get() = sp.getBoolean("night", false)
        set(v) = sp.edit().putBoolean("night", v).apply()

    var desktopMode: Boolean
        get() = sp.getBoolean("desktop", false)
        set(v) = sp.edit().putBoolean("desktop", v).apply()

    var searchEngine: String
        get() = sp.getString("engine", "google") ?: "google"
        set(v) = sp.edit().putString("engine", v).apply()

    var homepage: String
        get() = sp.getString("homepage", DEFAULT_HOME) ?: DEFAULT_HOME
        set(v) = sp.edit().putString("homepage", v).apply()

    /** WebView text zoom in percent (50..200). */
    var fontScale: Int
        get() = sp.getInt("font", 100)
        set(v) = sp.edit().putInt("font", v).apply()

    /** Newline-separated filter list URLs entered by the user. */
    var filterUrls: String
        get() = sp.getString("filter_urls", "") ?: ""
        set(v) = sp.edit().putString("filter_urls", v).apply()

    /** Last downloaded filter list text, loaded at startup. */
    var filterCache: String
        get() = sp.getString("filter_cache", "") ?: ""
        set(v) = sp.edit().putString("filter_cache", v).apply()

    /** Manually hidden elements, stored as "host##selector". */
    val hideRules: Set<String>
        get() = sp.getStringSet("hide_rules", emptySet())?.toSet() ?: emptySet()

    fun addHideRule(host: String, selector: String) {
        val updated = hideRules.toMutableSet()
        updated += "$host##$selector"
        sp.edit().putStringSet("hide_rules", updated).apply()
    }

    companion object {
        const val DEFAULT_HOME = "https://duckduckgo.com"
    }
}
