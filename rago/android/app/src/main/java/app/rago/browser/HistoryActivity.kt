package app.rago.browser

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ItemSimpleBinding

/** History panel — searchable, clearable. Secret tabs never write here. */
class HistoryActivity : AppCompatActivity() {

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
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(36, 36, 36, 20)
        }
        header.addView(TextView(this).apply {
            text = "‹"; textSize = 26f; setTextColor(0xFFEEF2FF.toInt()); setPadding(20, 0, 30, 0)
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text = "History"; textSize = 20f; setTextColor(0xFFEEF2FF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        header.addView(android.view.View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        header.addView(TextView(this).apply {
            text = "Clear all"; textSize = 12.5f; setTextColor(0xFFFB7185.toInt())
            background = getDrawable(R.drawable.chip_bg); setPadding(30, 16, 30, 16)
            isClickable = true
            setOnClickListener {
                AlertDialog.Builder(this@HistoryActivity)
                    .setTitle("Clear all history?")
                    .setPositiveButton("Clear") { _, _ -> db.clearHistory(); render() }
                    .setNegativeButton("Cancel", null).show()
            }
        })
        root.addView(header)

        val search = EditText(this).apply {
            hint = "Search history…"; textSize = 14f
            setTextColor(0xFFEEF2FF.toInt()); setHintTextColor(0xFF66738D.toInt())
            background = getDrawable(R.drawable.omni_bg); setPadding(36, 24, 36, 24)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(36, 0, 36, 20) }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty(); render() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            })
        }
        root.addView(search)

        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@HistoryActivity)
            layoutParams = LinearLayout.LayoutParams(-1, -1)
        }
        root.addView(list)
        setContentView(root)
        render()
    }

    private fun ago(ts: Long): String {
        val s = (System.currentTimeMillis() - ts) / 1000
        return when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60}m ago"
            s < 86400 -> "${s / 3600}h ago"
            else -> "${s / 86400}d ago"
        }
    }

    private class SimpleHolder(val bind: ItemSimpleBinding) : RecyclerView.ViewHolder(bind.root)

    private fun render() {
        val items = db.history(query)
        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = if (items.isEmpty()) 1 else items.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val b = ItemSimpleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                return SimpleHolder(b)
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val b = (holder as SimpleHolder).bind
                if (items.isEmpty()) {
                    b.rowIcon.text = "🕘"
                    b.rowTitle.text = "Nothing here yet"
                    b.rowSub.text = "History from secret tabs is never saved."
                    b.rowAction.text = ""
                    b.root.setOnClickListener { }
                    return
                }
                val h = items[position]
                b.rowIcon.text = "🕘"
                b.rowTitle.text = h.title.ifBlank { RagoLinks.hostOf(h.url) }
                b.rowSub.text = "${h.url} · ${ago(h.ts)}"
                b.rowAction.text = "›"
                b.root.setOnClickListener {
                    val host = TabSession.host
                    if (host != null) { host.createTab(secret = false, url = h.url); finish() }
                    else startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(h.url)).setClass(this@HistoryActivity, MainActivity::class.java))
                }
                b.root.setOnLongClickListener {
                    AlertDialog.Builder(this@HistoryActivity)
                        .setTitle("Remove from history?")
                        .setPositiveButton("Remove") { _, _ -> db.deleteHistory(h.id); render() }
                        .setNegativeButton("Cancel", null).show()
                    true
                }
            }
        }
    }
}
