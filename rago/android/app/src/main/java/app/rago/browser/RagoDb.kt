package app.rago.browser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Local stores, mirroring Soul's DbBook* helpers (bookmarks/folders/history/
 * passwords) with one deliberate hardening: RAGO's Android build sets
 * allowBackup="false" in the manifest, so the password DB is never uploaded.
 */
class RagoDb(context: Context) : SQLiteOpenHelper(context, "ragoDB", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, url TEXT UNIQUE, folderId INTEGER DEFAULT 0, ts INTEGER)")
        db.execSQL("CREATE TABLE folders (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT)")
        db.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT, title TEXT, ts INTEGER)")
        db.execSQL("CREATE TABLE passwords (id INTEGER PRIMARY KEY AUTOINCREMENT, host TEXT, user TEXT, pass TEXT)")
        db.execSQL("CREATE TABLE downloads (id INTEGER PRIMARY KEY, name TEXT, url TEXT, ts INTEGER)")
        db.execSQL("CREATE TABLE scripts (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, code TEXT, enabled INTEGER DEFAULT 1)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { /* recreate on bump */ }

    fun recordHistory(url: String, title: String) {
        val v = ContentValues().apply {
            put("url", url); put("title", title); put("ts", System.currentTimeMillis())
        }
        writableDatabase.insert("history", null, v)
    }

    fun isBookmarked(url: String): Boolean =
        readableDatabase.query("bookmarks", arrayOf("id"), "url=?", arrayOf(url), null, null, null).use { it.count > 0 }

    /** Returns true if a bookmark was removed. */
    fun deleteBookmark(url: String): Boolean =
        writableDatabase.delete("bookmarks", "url=?", arrayOf(url)) > 0

    fun addBookmark(name: String, url: String) {
        val v = ContentValues().apply {
            put("name", name); put("url", url); put("ts", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("bookmarks", null, v, android.content.ContentValues.CONFLICT_REPLACE)
    }

    fun recordDownload(managerId: Long, name: String, url: String) {
        val v = ContentValues().apply {
            put("id", managerId); put("name", name); put("url", url); put("ts", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("downloads", null, v, android.content.ContentValues.CONFLICT_REPLACE)
    }
}
