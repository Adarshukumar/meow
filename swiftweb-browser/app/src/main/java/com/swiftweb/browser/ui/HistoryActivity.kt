package com.swiftweb.browser.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.ClipboardManager
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.swiftweb.browser.MainActivity
import com.swiftweb.browser.R
import com.swiftweb.browser.data.AppDatabase
import com.swiftweb.browser.data.HistoryEntry
import com.swiftweb.browser.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class HistoryActivity : AppCompatActivity() {

    private lateinit var db: AppDatabase
    private lateinit var adapter: RowAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        db = AppDatabase.get(this)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setTitle(R.string.history)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }

        adapter = RowAdapter(
            onOpen = { open(it.url) },
            onLongPress = { copy(it.url) },
            onDelete = { remove(it.url) }
        )
        val list = findViewById<RecyclerView>(R.id.recycler)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        val empty = findViewById<TextView>(R.id.emptyView)
        lifecycleScope.launch {
            db.history().recent().collect { entries: List<HistoryEntry> ->
                adapter.submit(entries.map { RowAdapter.Row(it.id, it.title.ifBlank { it.url }, it.url) })
                empty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.list_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.m_clear_history) {
            lifecycleScope.launch(Dispatchers.IO) { db.history().clear() }
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun open(url: String) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_URL, url)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    private fun copy(url: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("url", url))
        toast(getString(R.string.copied))
    }

    private fun remove(url: String) {
        lifecycleScope.launch(Dispatchers.IO) { db.history().deleteUrl(url) }
    }
}
