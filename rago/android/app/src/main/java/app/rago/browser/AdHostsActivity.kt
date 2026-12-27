package app.rago.browser

import android.app.AlertDialog
import android.os.Bundle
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

/** Custom blocked hosts + subscription URLs (Settings → Adblock). */
class AdHostsActivity : AppCompatActivity() {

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
            text = "Adblock hosts"; textSize = 20f; setTextColor(0xFFEEF2FF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(header)

        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(36, 0, 36, 12)
        }
        val input = EditText(this).apply {
            hint = "ads.example.com"; textSize = 14f
            setTextColor(0xFFEEF2FF.toInt()); setHintTextColor(0xFF66738D.toInt())
            background = getDrawable(R.drawable.omni_bg); setPadding(28, 20, 28, 20)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val addBtn = TextView(this).apply {
            text = "Block"; textSize = 13f; setTextColor(0xFFFFFFFF.toInt())
            background = getDrawable(R.drawable.chip_bg); setPadding(32, 20, 32, 20)
            val lp = LinearLayout.LayoutParams(-2, -2); lp.marginStart = 16; layoutParams = lp
            isClickable = true
            setOnClickListener {
                val host = input.text.toString().trim().lowercase()
                    .removePrefix("https://").removePrefix("http://").substringBefore("/")
                if (host.isBlank() || !host.contains(".")) {
                    Toast.makeText(this@AdHostsActivity, "Enter a hostname like ads.example.com", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val hosts = RagoPrefs.customAdHosts().toMutableSet()
                if (hosts.add(host)) {
                    RagoPrefs.setCustomAdHosts(hosts)
                    AdBlock.init(this@AdHostsActivity)
                    Toast.makeText(this@AdHostsActivity, "Blocking $host", Toast.LENGTH_SHORT).show()
                    input.text?.clear()
                    render()
                } else Toast.makeText(this@AdHostsActivity, "Already blocked", Toast.LENGTH_SHORT).show()
            }
        }
        addRow.addView(input); addRow.addView(addBtn)
        root.addView(addRow)

        root.addView(TextView(this).apply {
            text = "Tap a host to unblock it. Subscriptions are managed in Settings → Adblock."
            textSize = 12f; setTextColor(0xFF66738D.toInt()); setPadding(36, 0, 36, 12)
        })

        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@AdHostsActivity)
            layoutParams = LinearLayout.LayoutParams(-1, -1)
        }
        root.addView(list)
        setContentView(root)
        render()
    }

    private class SimpleHolder(val bind: ItemSimpleBinding) : RecyclerView.ViewHolder(bind.root)

    private fun section(title: String): TextView = TextView(this).apply {
        text = title; textSize = 13f; setTextColor(0xFF9AA7C2.toInt())
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(36, 20, 36, 8)
    }

    private fun render() {
        val hosts = RagoPrefs.customAdHosts().sorted()
        val subs = RagoPrefs.str("adblockSubs").split(",").map { it.trim() }.filter { it.isNotEmpty() }
        // Materialize rows as (icon, title, sub, actionLabel) tuples.
        val rows = mutableListOf<Triple<String, String, String>>()
        rows.add(Triple("🛡", "${AdBlock.hostCount()} hosts loaded", "seed list + custom + subscriptions"))
        hosts.forEach { rows.add(Triple("🚫", it, "custom host — tap to unblock")) }
        subs.forEach { rows.add(Triple("🌐", it.take(48), "subscription — remove in Settings")) }

        list.adapter = object : RecyclerView.Adapter<SimpleHolder>() {
            override fun getItemCount() = rows.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SimpleHolder {
                val b = ItemSimpleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                return SimpleHolder(b)
            }
            override fun onBindViewHolder(holder: SimpleHolder, position: Int) {
                val b = holder.bind
                val (icon, title, sub) = rows[position]
                b.rowIcon.text = icon
                b.rowTitle.text = title
                b.rowSub.text = sub
                b.rowAction.text = if (position > 0 && position <= hosts.size) "✕" else ""
                b.root.setOnClickListener {
                    if (position in 1..hosts.size) {
                        val host = hosts[position - 1]
                        AlertDialog.Builder(this@AdHostsActivity)
                            .setTitle("Unblock $host?")
                            .setPositiveButton("Unblock") { _, _ ->
                                val set = RagoPrefs.customAdHosts().toMutableSet()
                                set.remove(host)
                                RagoPrefs.setCustomAdHosts(set)
                                AdBlock.init(this@AdHostsActivity)
                                render()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
            }
        }
    }
}
