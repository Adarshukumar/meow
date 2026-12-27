package app.rago.browser

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ActivitySettingsBinding
import app.rago.browser.databinding.ItemSimpleBinding

/** Settings top level — category list (mirrors the web build's settings rail). */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.settingsBack.setOnClickListener { finish() }
        binding.settingsList.layoutManager = LinearLayoutManager(this)
        binding.settingsList.adapter = object : RecyclerView.Adapter<SimpleHolder>() {
            override fun getItemCount() = SettingsCatalog.CATEGORIES.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SimpleHolder {
                val b = ItemSimpleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                return SimpleHolder(b)
            }
            override fun onBindViewHolder(holder: SimpleHolder, position: Int) {
                val cat = SettingsCatalog.CATEGORIES[position]
                val b = holder.bind
                b.rowIcon.text = cat.icon
                b.rowTitle.text = cat.title
                b.rowSub.text = "${cat.rows.size} option(s)"
                b.rowAction.text = "›"
                b.root.setOnClickListener {
                    startActivity(Intent(this@SettingsActivity, SettingsDetailActivity::class.java)
                        .putExtra(SettingsDetailActivity.EXTRA_CATEGORY, cat.id))
                }
            }
        }
    }

    private class SimpleHolder(val bind: ItemSimpleBinding) : RecyclerView.ViewHolder(bind.root)
}
