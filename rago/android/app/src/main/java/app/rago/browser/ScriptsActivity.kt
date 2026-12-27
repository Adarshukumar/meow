package app.rago.browser

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ItemSimpleBinding

/** Userscripts manager — list, enable/disable, edit, run-now, delete. */
class ScriptsActivity : AppCompatActivity() {

    private val db: RagoDb by lazy { RagoDb.get(this) }
    private lateinit var list: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0B0F19.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(36, 36, 36, 20)
        }
        header.addView(TextView(this).apply {
            text = "‹"; textSize = 26f; setTextColor(0xFFEEF2FF.toInt()); setPadding(20, 0, 30, 0)
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text = "Userscripts"; textSize = 20f; setTextColor(0xFFEEF2FF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        header.addView(android.view.View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        header.addView(TextView(this).apply {
            text = "＋ New"; textSize = 12.5f; setTextColor(0xFFEEF2FF.toInt())
            background = getDrawable(R.drawable.chip_bg); setPadding(30, 16, 30, 16)
            isClickable = true
            setOnClickListener { startActivity(Intent(this@ScriptsActivity, ScriptEditorActivity::class.java)) }
        })
        root.addView(header)
        root.addView(TextView(this).apply {
            text = "Scripts run at document-end on matching pages. Tap the power icon to enable/disable."
            textSize = 12f; setTextColor(0xFF66738D.toInt()); setPadding(36, 0, 36, 16)
        })
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ScriptsActivity)
            layoutParams = LinearLayout.LayoutParams(-1, -1)
        }
        root.addView(list)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private class SimpleHolder(val bind: ItemSimpleBinding) : RecyclerView.ViewHolder(bind.root)

    private fun render() {
        val items = db.scripts()
        list.adapter = object : RecyclerView.Adapter<SimpleHolder>() {
            override fun getItemCount() = if (items.isEmpty()) 1 else items.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SimpleHolder {
                val b = ItemSimpleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                return SimpleHolder(b)
            }
            override fun onBindViewHolder(holder: SimpleHolder, position: Int) {
                val b = holder.bind
                if (items.isEmpty()) {
                    b.rowIcon.text = "📜"
                    b.rowTitle.text = "No userscripts yet"
                    b.rowSub.text = "Tap ＋ New, or fetch a .user.js URL in the editor."
                    b.rowAction.text = ""
                    b.root.setOnClickListener { }
                    return
                }
                val entry = items[position]
                val pats = entry.meta.match + entry.meta.include
                b.rowIcon.text = "📜"
                b.rowTitle.text = entry.meta.name
                b.rowSub.text = (if (entry.enabled) "On · " else "Off · ") +
                    if (pats.isEmpty()) "all pages" else pats.joinToString(", ").take(60)
                b.rowAction.text = if (entry.enabled) "⏸" else "▶"
                b.rowAction.setOnClickListener {
                    db.setScriptEnabled(entry.id, !entry.enabled)
                    Toast.makeText(this@ScriptsActivity,
                        if (word(entry)) "Enabled" else "Disabled", Toast.LENGTH_SHORT).show()
                    render()
                }
                b.root.setOnClickListener {
                    startActivity(Intent(this@ScriptsActivity, ScriptEditorActivity::class.java)
                        .putExtra(ScriptEditorActivity.EXTRA_ID, entry.id))
                }
                b.root.setOnLongClickListener {
                    showEntryMenu(entry)
                    true
                }
            }
        }
    }

    private fun word(entry: ScriptEntry): Boolean = !entry.enabled

    private fun showEntryMenu(entry: ScriptEntry) {
        val options = arrayOf("Edit", "Run now on active tab", if (entry.enabled) "Disable" else "Enable", "Delete")
        AlertDialog.Builder(this)
            .setTitle(entry.meta.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(this, ScriptEditorActivity::class.java)
                        .putExtra(ScriptEditorActivity.EXTRA_ID, entry.id))
                    1 -> {
                        val tab = TabSession.active()
                        if (tab == null) {
                            Toast.makeText(this, "No active tab — open a page first", Toast.LENGTH_SHORT).show()
                        } else {
                            tab.webView.evaluateJavascript(entry.code, null)
                            Toast.makeText(this, "Ran on ${tab.host}", Toast.LENGTH_SHORT).show()
                        }
                    }
                    2 -> { db.setScriptEnabled(entry.id, !entry.enabled); render() }
                    3 -> AlertDialog.Builder(this)
                        .setTitle("Delete script?")
                        .setMessage(entry.meta.name)
                        .setPositiveButton("Delete") { _, _ -> db.deleteScript(entry.id); render() }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
