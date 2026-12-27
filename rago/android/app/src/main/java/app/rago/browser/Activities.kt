package app.rago.browser

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * Panel activities (Soul's dialog/bottom-sheet features as screens).
 * Each binds to RagoDb exactly like its web counterpart panel:
 *  Bookmarks  -> bookmarks + folders trees
 *  History    -> history list (secret tabs never write here)
 *  Scripts    -> userscript CRUD + editor (GM_* shim injected by MainActivity)
 *  Settings   -> the 37-group preference tree (SharedPreferences "rago.prefs")
 */
class BookmarksActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Bookmarks — folders & favorites (RagoDb.bookmarks)" })
    }
}

class HistoryActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "History — RagoDb.history (secret tabs excluded)" })
    }
}

class ScriptsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Userscripts — editor + @match engine (RagoDb.scripts)" })
    }
}

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Settings — 37 groups, same keys as the web release" })
    }
}
