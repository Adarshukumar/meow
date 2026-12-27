package app.rago.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * One-file backup (JSON) — byte-compatible with the web release's export:
 * {app:"RAGO", version, exportedAt, settings, sites, bookmarks, folders,
 *  history, passwords, scripts, downloads, quickAccess, adblockHosts}.
 * Import clears the stores and restores everything, then the caller
 * recreates AdBlock + reloads UI. (Google Drive needs the user's own
 * OAuth client on both builds — steps documented in rago/README.md.)
 */
object BackupEngine {

    fun exportJson(context: Context, db: RagoDb): String {
        val root = JSONObject()
        root.put("app", "RAGO")
        root.put("version", "1.0.0")
        root.put("exportedAt", java.util.Date().toString())

        val settings = JSONObject()
        RagoPrefs.raw().all.forEach { (k, v) ->
            when (v) {
                is Boolean -> settings.put(k, v)
                is String -> settings.put(k, v)
                is Int -> settings.put(k, v)
                is Long -> settings.put(k, v)
                is Float -> settings.put(k, v.toDouble())
                is Set<*> -> settings.put(k, JSONArray(v.toList()))
            }
        }
        root.put("settings", settings)

        val sites = JSONObject()
        RagoPrefs.allSites().forEach { (host, obj) -> sites.put(host, obj) }
        root.put("sites", sites)

        root.put("bookmarks", JSONArray(db.bookmarks().map {
            JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("folderId", it.folderId).put("ts", it.ts)
        }))
        root.put("folders", JSONArray(db.folders().map {
            JSONObject().put("id", it.id).put("name", it.name)
        }))
        root.put("history", JSONArray(db.history(limit = 1000).map {
            JSONObject().put("id", it.id).put("url", it.url).put("title", it.title).put("ts", it.ts)
        }))
        root.put("passwords", JSONArray(db.passwords().map {
            JSONObject().put("id", it.id).put("host", it.host).put("user", it.user).put("pass", it.pass).put("ts", it.ts)
        }))
        root.put("scripts", JSONArray(db.scripts().map {
            JSONObject().put("id", it.id).put("name", it.name).put("code", it.code).put("enabled", it.enabled).put("ts", it.ts)
        }))
        root.put("downloads", JSONArray(db.downloads().map {
            JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("mime", it.mime).put("ts", it.ts)
        }))
        root.put("quickAccess", JSONArray(RagoPrefs.quickAccess().map {
            JSONObject().put("name", it.first).put("url", it.second)
        }))
        root.put("adblockHosts", JSONArray(RagoPrefs.customAdHosts().toList()))
        return root.toString(2)
    }

    /** Restore a backup. Returns a human-readable result message. */
    fun importJson(context: Context, db: RagoDb, text: String): String {
        val root = try { JSONObject(text) } catch (_: Exception) { return "Not a RAGO backup file" }
        if (root.optString("app") != "RAGO") return "Not a RAGO backup file"

        // Settings (type-faithful restore)
        root.optJSONObject("settings")?.let { settings ->
            val e = RagoPrefs.raw().edit()
            settings.keys().forEach { k ->
                when (val v = settings.opt(k)) {
                    is Boolean -> e.putBoolean(k, v)
                    is String -> e.putString(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Double -> {
                        // ints we wrote come back as Int/Long above; floats as Double
                        if (v % 1.0 == 0.0 && v in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) e.putInt(k, v.toInt())
                        else e.putFloat(k, v.toFloat())
                    }
                    is JSONArray -> {
                        val set = mutableSetOf<String>()
                        for (i in 0 until v.length()) set.add(v.optString(i))
                        e.putStringSet(k, set)
                    }
                }
            }
            e.apply()
        }

        root.optJSONObject("sites")?.let { sites ->
            RagoPrefs.clearAllSites()
            sites.keys().forEach { host ->
                RagoPrefs.raw().edit().putString("site:$host", sites.optJSONObject(host)?.toString() ?: "{}").apply()
            }
        }

        db.writableDatabase.beginTransaction()
        try {
            listOf("bookmarks", "folders", "history", "passwords", "scripts", "downloads").forEach {
                db.writableDatabase.delete(it, null, null)
            }
            fun rows(key: String) = root.optJSONArray(key) ?: JSONArray()
            for (i in 0 until rows("folders").length()) {
                val o = rows("folders").getJSONObject(i)
                db.addFolder(o.optString("name"))
            }
            // Folder ids are not preserved across import (names keep the tree simple);
            // bookmarks land in Favorites like a fresh install.
            for (i in 0 until rows("bookmarks").length()) {
                val o = rows("bookmarks").getJSONObject(i)
                db.addBookmark(o.optString("name"), o.optString("url"))
            }
            for (i in 0 until rows("history").length()) {
                val o = rows("history").getJSONObject(i)
                db.recordHistory(o.optString("url"), o.optString("title"))
            }
            for (i in 0 until rows("passwords").length()) {
                val o = rows("passwords").getJSONObject(i)
                db.addPassword(o.optString("host"), o.optString("user"), o.optString("pass"))
            }
            for (i in 0 until rows("scripts").length()) {
                val o = rows("scripts").getJSONObject(i)
                db.saveScript(ScriptEntry(code = o.optString("code"), enabled = o.optBoolean("enabled", true)))
            }
            for (i in 0 until rows("downloads").length()) {
                val o = rows("downloads").getJSONObject(i)
                db.recordDownload(o.optLong("id"), o.optString("name"), o.optString("url"), o.optString("mime"))
            }
            db.writableDatabase.setTransactionSuccessful()
        } finally {
            db.writableDatabase.endTransaction()
        }

        root.optJSONArray("quickAccess")?.let { arr ->
            val items = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i); items.add(o.optString("name") to o.optString("url"))
            }
            if (items.isNotEmpty()) RagoPrefs.setQuickAccess(items)
        }
        root.optJSONArray("adblockHosts")?.let { arr ->
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) set.add(arr.optString(i))
            RagoPrefs.setCustomAdHosts(set)
        }
        AdBlock.init(context)
        return "Backup imported"
    }
}
