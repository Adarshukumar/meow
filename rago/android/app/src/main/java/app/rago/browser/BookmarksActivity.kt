package app.rago.browser

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ItemSimpleBinding

/** Bookmarks panel — folder tree (Soul's DbBookMark) with search. */
class BookmarksActivity : AppCompatActivity() {

    private val db: RagoDb by lazy { RagoDb.get(this) }
    private lateinit var list: RecyclerView
    private var query: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0B0F19.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(36, 36, 36, 20)
        }
        val back = TextView(this).apply {
            text = "‹"; textSize = 26f; setTextColor(0xFFEEF2FF.toInt()); setPadding(20, 0, 30, 0)
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "Bookmarks"; textSize = 20f; setTextColor(0xFFEEF2FF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val addFolder = headerButton("＋ Folder") {
            promptText("New folder", "Folder name") { name ->
                if (name.isNotBlank()) { db.addFolder(name); render() }
            }
        }
        val addBm = headerButton("＋ Add") {
            promptBookmark()
        }
        header.addView(back); header.addView(title)
        header.addView(android.view.View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        header.addView(addFolder); header.addView(addBm)
        root.addView(header)

        val search = EditText(this).apply {
            hint = "Search bookmarks…"; textSize = 14f
            setTextColor(0xFFEEF2FF.toInt()); setHintTextColor(0xFF66738D.toInt())
            background = getDrawable(R.drawable.omni_bg)
            setPadding(36, 24, 36, 24)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(36, 0, 36, 20) }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty(); render() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            })
        }
        root.addView(search)

        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@BookmarksActivity)
            layoutParams = LinearLayout.LayoutParams(-1, -1)
        }
        root.addView(list)
        setContentView(root)
        render()
    }

    private fun headerButton(label: String, action: () -> Unit): TextView =
        TextView(this).apply {
            text = label; textSize = 12.5f; setTextColor(0xFFEEF2FF.toInt())
            background = getDrawable(R.drawable.chip_bg)
            setPadding(30, 16, 30, 16)
            val lp = LinearLayout.LayoutParams(-2, -2); lp.marginStart = 16
            layoutParams = lp
            isClickable = true
            setOnClickListener { action() }
        }

    private sealed class Row {
        data class FolderHeader(val folder: Folder, val count: Int) : Row()
        data class FavoriteHeader(val count: Int) : Row()
        data class Entry(val bookmark: Bookmark) : Row()
        object Empty : Row()
    }

    private class SimpleHolder(val bind: ItemSimpleBinding) : RecyclerView.ViewHolder(bind.root)

    private fun render() {
        val folders = db.folders()
        var books = db.bookmarks(query)
        val rows = mutableListOf<Row>()
        folders.forEach { f ->
            val inFolder = books.filter { it.folderId == f.id }
            rows.add(Row.FolderHeader(f, inFolder.size))
            inFolder.forEach { rows.add(Row.Entry(it)) }
        }
        val rootBooks = books.filter { it.folderId == 0L }
        if (rootBooks.isNotEmpty() || folders.isEmpty()) {
            rows.add(Row.FavoriteHeader(rootBooks.size))
            rootBooks.forEach { rows.add(Row.Entry(it)) }
        }
        if (rows.isEmpty()) rows.add(Row.Empty)

        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = rows.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val b = ItemSimpleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                return SimpleHolder(b)
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val b = (holder as SimpleHolder).bind
                when (val row = rows[position]) {
                    is Row.FolderHeader -> {
                        b.rowIcon.text = "📁"
                        b.rowTitle.text = row.folder.name
                        b.rowSub.text = "${row.count} bookmark(s)"
                        b.rowAction.text = "✕"
                        b.rowAction.setOnClickListener {
                            AlertDialog.Builder(this@BookmarksActivity)
                                .setTitle("Delete folder?")
                                .setMessage("“${row.folder.name}” bookmarks move to Favorites.")
                                .setPositiveButton("Delete") { _, _ -> db.deleteFolder(row.folder.id); render() }
                                .setNegativeButton("Cancel", null).show()
                        }
                        b.root.setOnClickListener { /* headers are passive */ }
                        b.root.setOnLongClickListener { false }
                    }
                    is Row.FavoriteHeader -> {
                        b.rowIcon.text = "⭐"
                        b.rowTitle.text = "Favorites"
                        b.rowSub.text = "${row.count} bookmark(s)"
                        b.rowAction.text = "›"
                        b.root.setOnClickListener { }
                        b.root.setOnLongClickListener { false }
                    }
                    is Row.Entry -> {
                        val bm = row.bookmark
                        b.rowIcon.text = "🔖"
                        b.rowTitle.text = bm.name.ifBlank { RagoLinks.hostOf(bm.url) }
                        b.rowSub.text = bm.url
                        b.rowAction.text = "›"
                        b.root.setOnClickListener { openUrl(bm.url) }
                        b.root.setOnLongClickListener {
                            AlertDialog.Builder(this@BookmarksActivity)
                                .setTitle("Delete bookmark?")
                                .setMessage(bm.name.ifBlank { bm.url })
                                .setPositiveButton("Delete") { _, _ -> db.deleteBookmarkById(bm.id); render() }
                                .setNegativeButton("Cancel", null).show()
                            true
                        }
                    }
                    is Row.Empty -> {
                        b.rowIcon.text = "🔖"
                        b.rowTitle.text = "No bookmarks yet"
                        b.rowSub.text = "Tap ☆ while browsing any page."
                        b.rowAction.text = ""
                        b.root.setOnClickListener { }
                    }
                }
            }
        }
    }

    private fun openUrl(url: String) {
        val host = TabSession.host
        if (host != null) {
            host.createTab(secret = false, url = url)
            finish()
        } else {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setClass(this, MainActivity::class.java))
            finish()
        }
    }

    private fun promptText(title: String, hint: String, cb: (String) -> Unit) {
        val input = EditText(this).apply { this.hint = hint }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(48, 24, 48, 0); addView(input)
        }
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("OK") { _, _ -> cb(input.text.toString().trim()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun promptBookmark() {
        val nameInput = EditText(this).apply { hint = "Name" }
        val urlInput = EditText(this).apply { hint = "URL" }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(48, 24, 48, 0)
            addView(nameInput); addView(urlInput)
        }
        AlertDialog.Builder(this).setTitle("Add bookmark").setView(box)
            .setPositiveButton("Add") { _, _ ->
                val url = urlInput.text.toString().trim()
                if (url.isEmpty()) return@setPositiveButton
                val full = if (url.startsWith("http")) url else "https://$url"
                val name = nameInput.text.toString().trim().ifBlank { RagoLinks.hostOf(full) }
                db.addBookmark(name, full)
                render()
            }
            .setNegativeButton("Cancel", null).show()
    }
}
