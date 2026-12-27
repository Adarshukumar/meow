package app.rago.browser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Local stores — Soul's DbBook* pattern (SQLiteOpenHelper per store family):
 * bookmarks (+folders), history, passwords, downloads, scripts.
 * Hardening vs Soul: manifest sets allowBackup="false", so passwords.db
 * contents are never swept into cloud backups (Soul 1.4.13 included its
 * DbBookPass.db in Auto Backup — one of our audit findings).
 * Secret tabs never write here (enforced by callers).
 */
class RagoDb(context: Context) : SQLiteOpenHelper(context, "ragoDB", null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, url TEXT UNIQUE, folderId INTEGER DEFAULT 0, ts INTEGER)")
        db.execSQL("CREATE TABLE folders (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT)")
        db.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT, title TEXT, ts INTEGER)")
        db.execSQL("CREATE TABLE passwords (id INTEGER PRIMARY KEY AUTOINCREMENT, host TEXT, user TEXT, pass TEXT, ts INTEGER)")
        db.execSQL("CREATE TABLE downloads (id INTEGER PRIMARY KEY, name TEXT, url TEXT, mime TEXT, ts INTEGER)")
        db.execSQL("CREATE TABLE scripts (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, code TEXT, enabled INTEGER DEFAULT 1, ts INTEGER)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        // v1 is the first shipped schema; add migrations here before bumping.
    }

    /* ── Bookmarks ──────────────────────────────────────────────── */
    fun addBookmark(name: String, url: String, folderId: Long = 0): Long {
        val v = ContentValues().apply {
            put("name", name); put("url", url); put("folderId", folderId); put("ts", System.currentTimeMillis())
        }
        return writableDatabase.insertWithOnConflict("bookmarks", null, v, android.content.ContentValues.CONFLICT_REPLACE)
    }

    /** Returns true if a bookmark was removed. */
    fun deleteBookmark(url: String): Boolean =
        writableDatabase.delete("bookmarks", "url=?", arrayOf(url)) > 0

    fun deleteBookmarkById(id: Long): Boolean =
        writableDatabase.delete("bookmarks", "id=?", arrayOf(id.toString())) > 0

    fun isBookmarked(url: String): Boolean =
        readableDatabase.query("bookmarks", arrayOf("id"), "url=?", arrayOf(url), null, null, null).use { it.count > 0 }

    fun bookmarks(query: String = ""): List<Bookmark> {
        val out = mutableListOf<Bookmark>()
        val sel = if (query.isBlank()) null else "(name LIKE ? OR url LIKE ?)"
        val args = if (query.isBlank()) null else arrayOf("%$query%", "%$query%")
        readableDatabase.query("bookmarks", null, sel, args, null, null, "name COLLATE NOCASE ASC").use { c ->
            while (c.moveToNext()) out.add(
                Bookmark(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getLong(3), c.getLong(4))
            )
        }
        return out
    }

    fun addFolder(name: String): Long {
        val v = ContentValues().apply { put("name", name) }
        return writableDatabase.insert("folders", null, v)
    }

    fun folders(): List<Folder> {
        val out = mutableListOf<Folder>()
        readableDatabase.query("folders", null, null, null, null, null, "name COLLATE NOCASE ASC").use { c ->
            while (c.moveToNext()) out.add(Folder(c.getLong(0), c.getString(1) ?: ""))
        }
        return out
    }

    fun deleteFolder(id: Long) {
        writableDatabase.delete("folders", "id=?", arrayOf(id.toString()))
        val v = ContentValues().apply { put("folderId", 0) }
        writableDatabase.update("bookmarks", v, "folderId=?", arrayOf(id.toString()))
    }

    /* ── History ────────────────────────────────────────────────── */
    fun recordHistory(url: String, title: String) {
        if (url.startsWith("about:") || url.isBlank()) return
        val v = ContentValues().apply {
            put("url", url); put("title", title); put("ts", System.currentTimeMillis())
        }
        writableDatabase.insert("history", null, v)
    }

    fun history(query: String = "", limit: Int = 300): List<HistoryEntry> {
        val out = mutableListOf<HistoryEntry>()
        val sel = if (query.isBlank()) null else "(title LIKE ? OR url LIKE ?)"
        val args = if (query.isBlank()) null else arrayOf("%$query%", "%$query%")
        readableDatabase.query("history", null, sel, args, null, null, "ts DESC", limit.toString()).use { c ->
            while (c.moveToNext()) out.add(HistoryEntry(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getLong(3)))
        }
        return out
    }

    fun deleteHistory(id: Long) = writableDatabase.delete("history", "id=?", arrayOf(id.toString()))
    fun clearHistory() = writableDatabase.delete("history", null, null)

    /* ── Passwords ──────────────────────────────────────────────── */
    fun addPassword(host: String, user: String, pass: String): Long {
        val v = ContentValues().apply {
            put("host", host.lowercase()); put("user", user); put("pass", pass); put("ts", System.currentTimeMillis())
        }
        return writableDatabase.insert("passwords", null, v)
    }

    fun passwords(): List<PasswordEntry> {
        val out = mutableListOf<PasswordEntry>()
        readableDatabase.query("passwords", null, null, null, null, null, "host ASC, user ASC").use { c ->
            while (c.moveToNext()) out.add(
                PasswordEntry(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "", c.getLong(4))
            )
        }
        return out
    }

    fun passwordFor(host: String): PasswordEntry? =
        passwords().firstOrNull { it.host.equals(host, ignoreCase = true) }

    fun deletePassword(id: Long) = writableDatabase.delete("passwords", "id=?", arrayOf(id.toString()))

    fun clearPasswords() = writableDatabase.delete("passwords", null, null)

    /* ── Downloads ──────────────────────────────────────────────── */
    fun recordDownload(managerId: Long, name: String, url: String, mime: String = "") {
        val v = ContentValues().apply {
            put("id", managerId); put("name", name); put("url", url); put("mime", mime); put("ts", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("downloads", null, v, android.content.ContentValues.CONFLICT_REPLACE)
    }

    fun downloads(): List<DownloadEntry> {
        val out = mutableListOf<DownloadEntry>()
        readableDatabase.query("downloads", null, null, null, null, null, "ts DESC").use { c ->
            while (c.moveToNext()) out.add(
                DownloadEntry(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "", -1, c.getLong(4))
            )
        }
        return out
    }

    fun deleteDownload(id: Long) = writableDatabase.delete("downloads", "id=?", arrayOf(id.toString()))
    fun clearDownloads() = writableDatabase.delete("downloads", null, null)

    /* ── Userscripts ────────────────────────────────────────────── */
    fun scripts(): List<ScriptEntry> {
        val out = mutableListOf<ScriptEntry>()
        readableDatabase.query("scripts", null, null, null, null, null, "name COLLATE NOCASE ASC").use { c ->
            while (c.moveToNext()) out.add(
                ScriptEntry(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getInt(3) == 1, c.getLong(4))
            )
        }
        return out
    }

    fun script(id: Long): ScriptEntry? = scripts().firstOrNull { it.id == id }

    fun saveScript(entry: ScriptEntry): Long {
        val v = ContentValues().apply {
            put("name", entry.meta.name); put("code", entry.code)
            put("enabled", if (entry.enabled) 1 else 0); put("ts", System.currentTimeMillis())
        }
        return if (entry.id > 0) {
            writableDatabase.update("scripts", v, "id=?", arrayOf(entry.id.toString()))
            entry.id
        } else writableDatabase.insert("scripts", null, v)
    }

    fun setScriptEnabled(id: Long, enabled: Boolean) {
        val v = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        writableDatabase.update("scripts", v, "id=?", arrayOf(id.toString()))
    }

    fun deleteScript(id: Long) = writableDatabase.delete("scripts", "id=?", arrayOf(id.toString()))

    companion object {
        const val DB_VERSION = 1

        @Volatile
        private var instance: RagoDb? = null

        /** Process-wide shared helper (SQLiteOpenHelper is thread-safe). */
        fun get(context: Context): RagoDb =
            instance ?: synchronized(this) {
                instance ?: RagoDb(context.applicationContext).also { instance = it }
            }
    }
}
