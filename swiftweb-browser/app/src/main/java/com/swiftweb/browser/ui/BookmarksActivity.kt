package com.swiftweb.browser.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.swiftweb.browser.MainActivity
import com.swiftweb.browser.R
import com.swiftweb.browser.data.AppDatabase
import com.swiftweb.browser.data.Bookmark
import com.swiftweb.browser.util.BookmarkIO
import com.swiftweb.browser.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BookmarksActivity : AppCompatActivity() {

    private lateinit var db: AppDatabase
    private lateinit var adapter: RowAdapter
    private var items: List<Bookmark> = emptyList()

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/html")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val html = BookmarkIO.toNetscapeHtml(db.bookmarks().snapshot())
            contentResolver.openOutputStream(uri)?.use { it.write(html.toByteArray(Charsets.UTF_8)) }
            runOnUiThread { applicationContext.toast(getString(R.string.exported_ok)) }
        }
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val parsed = BookmarkIO.parse(text)
            for ((url, title) in parsed) {
                if (db.bookmarks().countFor(url) == 0) {
                    db.bookmarks().insert(Bookmark(title = title.ifBlank { url }, url = url))
                }
            }
            runOnUiThread { applicationContext.toast(getString(R.string.imported_count, parsed.size)) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        db = AppDatabase.get(this)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setTitle(R.string.bookmarks)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }

        findViewById<View>(R.id.footerActions).visibility = View.VISIBLE
        findViewById<MaterialButton>(R.id.importBtn).setOnClickListener {
            importLauncher.launch(arrayOf("text/html", "text/plain"))
        }
        findViewById<MaterialButton>(R.id.exportBtn).setOnClickListener {
            exportLauncher.launch("swiftweb-bookmarks.html")
        }

        adapter = RowAdapter(
            onOpen = { open(it.url) },
            onLongPress = { edit(it) },
            onDelete = { delete(it) }
        )
        val list = findViewById<RecyclerView>(R.id.recycler)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        val empty = findViewById<TextView>(R.id.emptyView)
        lifecycleScope.launch {
            db.bookmarks().all().collect { bookmarks ->
                items = bookmarks
                adapter.submit(bookmarks.map { RowAdapter.Row(it.id, it.title.ifBlank { it.url }, it.url) })
                empty.visibility = if (bookmarks.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun open(url: String) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_URL, url)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    private fun edit(row: RowAdapter.Row) {
        val bookmark = items.find { it.id == row.id } ?: return
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val titleInput = EditText(this).apply { setText(bookmark.title); hint = getString(R.string.title) }
        val urlInput = EditText(this).apply { setText(bookmark.url); hint = getString(R.string.url) }
        container.addView(titleInput)
        container.addView(urlInput)

        AlertDialog.Builder(this)
            .setTitle(R.string.edit)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val newTitle = titleInput.text.toString().ifBlank { bookmark.url }
                val newUrl = urlInput.text.toString().trim()
                if (newUrl.isNotEmpty()) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        db.bookmarks().update(bookmark.copy(title = newTitle, url = newUrl))
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun delete(row: RowAdapter.Row) {
        val bookmark = items.find { it.id == row.id } ?: return
        lifecycleScope.launch(Dispatchers.IO) { db.bookmarks().delete(bookmark) }
    }
}
