package app.rago.browser

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ItemSimpleBinding

/**
 * Password vault — Soul's DbBookPass equivalent. Entries are stored in the
 * local SQLite vault (plain text on-device; export is explicitly warned).
 * RAGO's manifest sets allowBackup=false so the vault never leaves via
 * cloud backup.
 */
class PasswordsActivity : AppCompatActivity() {

    private val db: RagoDb by lazy { RagoDb.get(this) }
    private lateinit var list: RecyclerView
    private var query: String = ""
    private val revealed = mutableSetOf<Long>()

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
            text = "Passwords"; textSize = 20f; setTextColor(0xFFEEF2FF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        header.addView(android.view.View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        header.addView(TextView(this).apply {
            text = "＋ Add"; textSize = 12.5f; setTextColor(0xFFEEF2FF.toInt())
            background = getDrawable(R.drawable.chip_bg); setPadding(30, 16, 30, 16)
            isClickable = true
            setOnClickListener { promptAdd() }
        })
        root.addView(header)

        val search = EditText(this).apply {
            hint = "Search host or user…"; textSize = 14f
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
            layoutManager = LinearLayoutManager(this@PasswordsActivity)
            layoutParams = LinearLayout.LayoutParams(-1, -1)
        }
        root.addView(list)

        root.addView(TextView(this).apply {
            text = "Stored locally on this device only (not encrypted). Never share exports."
            textSize = 11.5f; setTextColor(0xFFFB7185.toInt()); setPadding(36, 12, 36, 20)
        })
        setContentView(root)
        render()
    }

    private class SimpleHolder(val bind: ItemSimpleBinding) : RecyclerView.ViewHolder(bind.root)

    private fun render() {
        val all = db.passwords()
        val items = all.filter {
            query.isBlank() || it.host.contains(query, true) || it.user.contains(query, true)
        }
        list.adapter = object : RecyclerView.Adapter<SimpleHolder>() {
            override fun getItemCount() = if (items.isEmpty()) 1 else items.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SimpleHolder {
                val b = ItemSimpleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                return SimpleHolder(b)
            }
            override fun onBindViewHolder(holder: SimpleHolder, position: Int) {
                val b = holder.bind
                if (items.isEmpty()) {
                    b.rowIcon.text = "🔑"
                    b.rowTitle.text = if (all.isEmpty()) "Vault is empty" else "No matches"
                    b.rowSub.text = "RAGO asks before saving a login while you browse."
                    b.rowAction.text = ""
                    b.root.setOnClickListener { }
                    return
                }
                val entry = items[position]
                val shown = entry.id in revealed
                b.rowIcon.text = "🔑"
                b.rowTitle.text = entry.host
                b.rowSub.text = "${entry.user} · ${if (shown) entry.pass else "•".repeat(entry.pass.length.coerceIn(4, 16))}"
                b.rowAction.text = if (shown) "🙈" else "👁"
                b.rowAction.setOnClickListener {
                    if (shown) revealed.remove(entry.id) else revealed.add(entry.id)
                    render()
                }
                b.root.setOnClickListener { showEntry(entry) }
                b.root.setOnLongClickListener { confirmDelete(entry); true }
            }
        }
    }

    private fun showEntry(entry: PasswordEntry) {
        AlertDialog.Builder(this)
            .setTitle("${entry.host}")
            .setMessage("User: ${entry.user}\nPassword: ${entry.pass}")
            .setPositiveButton("Copy password") { _, _ -> copy(entry.pass, "Password copied") }
            .setNeutralButton("Copy username") { _, _ -> copy(entry.user, "Username copied") }
            .setNegativeButton("Delete") { _, _ -> confirmDelete(entry) }
            .show()
    }

    private fun confirmDelete(entry: PasswordEntry) {
        AlertDialog.Builder(this)
            .setTitle("Delete password?")
            .setMessage("${entry.user} @ ${entry.host}")
            .setPositiveButton("Delete") { _, _ ->
                db.deletePassword(entry.id)
                revealed.remove(entry.id)
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun copy(text: String, msg: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("rago", text))
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun promptAdd() {
        val host = EditText(this).apply { hint = "Host (e.g. example.com)" }
        val user = EditText(this).apply { hint = "Username / email" }
        val pass = EditText(this).apply {
            hint = "Password"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(48, 24, 48, 0)
            addView(host); addView(user); addView(pass)
        }
        AlertDialog.Builder(this)
            .setTitle("Add password")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val h = host.text.toString().trim()
                if (h.isEmpty()) return@setPositiveButton
                db.addPassword(h, user.text.toString().trim(), pass.text.toString())
                Toast.makeText(this, "Saved for $h", Toast.LENGTH_SHORT).show()
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
