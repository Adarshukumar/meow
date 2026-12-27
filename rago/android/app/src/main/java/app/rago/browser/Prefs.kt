package app.rago.browser

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Typed preferences — the exact same keys/defaults as the web release
 * (rago/web/app.js DEFAULTS), so BackupEngine JSON is interchangeable.
 * Per-site overrides live under "site:<host>" as JSON (Soul's per-domain
 * WebSettings equivalents: js on/off, UA, adblock, granted permissions).
 */
object RagoPrefs {

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("rago.prefs", Context.MODE_PRIVATE)
    }

    fun raw(): SharedPreferences = prefs

    fun bool(key: String, def: Boolean = false): Boolean = prefs.getBoolean(key, def)
    fun setBool(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()

    fun str(key: String, def: String = ""): String = prefs.getString(key, def) ?: def
    fun setStr(key: String, value: String) = prefs.edit().putString(key, value).apply()

    fun int(key: String, def: Int = 0): Int = prefs.getInt(key, def)
    fun setInt(key: String, value: Int) = prefs.edit().putInt(key, value).apply()

    fun float(key: String, def: Float = 1f): Float = prefs.getFloat(key, def)
    fun setFloat(key: String, value: Float) = prefs.edit().putFloat(key, value).apply()

    fun remove(key: String) = prefs.edit().remove(key).apply()

    /* ── Default-browser essentials (read hot in WebEngine) ─────── */
    fun jsDefault(): Boolean = bool("jsDefault", true)
    fun blockPopups(): Boolean = bool("blockPopups", true)
    fun adblockEnabled(): Boolean = bool("adblock", true)
    fun userAgent(): String = str("ua", "mobile")

    /* ── Per-site settings ──────────────────────────────────────── */
    private fun siteKey(host: String) = "site:$host"

    fun siteFor(host: String): JSONObject {
        if (host.isEmpty()) return JSONObject()
        val raw = prefs.getString(siteKey(host), null) ?: return JSONObject()
        return try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
    }

    fun setSite(host: String, field: String, value: Any) {
        if (host.isEmpty()) return
        val obj = siteFor(host)
        when (value) {
            is Boolean -> obj.put(field, value)
            is String -> obj.put(field, value)
            is Int -> obj.put(field, value)
        }
        prefs.edit().putString(siteKey(host), obj.toString()).apply()
    }

    fun clearSite(host: String) = prefs.edit().remove(siteKey(host)).apply()

    fun allSites(): Map<String, JSONObject> {
        val out = mutableMapOf<String, JSONObject>()
        prefs.all.forEach { (k, v) ->
            if (k.startsWith("site:") && v is String) {
                try { out[k.removePrefix("site:")] = JSONObject(v) } catch (_: Exception) { }
            }
        }
        return out
    }

    fun clearAllSites() {
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith("site:") }.forEach { e.remove(it) }
        e.apply()
    }

    /* ── Adblock custom hosts ─────────────────────────────────____ */
    fun customAdHosts(): Set<String> = prefs.getStringSet("adhosts_custom", emptySet()) ?: emptySet()
    fun setCustomAdHosts(hosts: Set<String>) = prefs.edit().putStringSet("adhosts_custom", hosts).apply()

    /* ── Quick access (name → url pairs, JSON array) ────────────── */
    fun quickAccess(): MutableList<Pair<String, String>> {
        val raw = prefs.getString("quickAccess", null)
        if (raw != null) {
            return try {
                val arr = JSONArray(raw)
                MutableList(arr.length()) { val o = arr.getJSONObject(it); (o.optString("name") to o.optString("url")) }
            } catch (_: Exception) { defaultQuick() }
        }
        return defaultQuick()
    }

    fun setQuickAccess(items: List<Pair<String, String>>) {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("name", it.first).put("url", it.second)) }
        prefs.edit().putString("quickAccess", arr.toString()).apply()
    }

    fun defaultQuick(): MutableList<Pair<String, String>> = mutableListOf(
        "Wikipedia" to "https://www.wikipedia.org",
        "MDN Web Docs" to "https://developer.mozilla.org",
        "GitHub" to "https://github.com",
        "Internet Archive" to "https://archive.org",
        "BBC News" to "https://www.bbc.com/news",
        "Example" to "https://example.com",
        "DuckDuckGo" to "https://duckduckgo.com",
        "Wikimedia Commons" to "https://commons.wikimedia.org"
    )

    /* ── PIN lock ───────────────────────────────────────────────── */
    fun pinHash(): String? = prefs.getString("pin_hash", null)
    fun setPinHash(hash: String?) {
        val e = prefs.edit()
        if (hash == null) e.remove("pin_hash") else e.putString("pin_hash", hash)
        e.apply()
    }
    fun hasPin(): Boolean = pinHash() != null
}
