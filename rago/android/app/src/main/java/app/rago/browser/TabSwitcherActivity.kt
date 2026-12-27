package app.rago.browser

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ActivityTabSwitcherBinding
import app.rago.browser.databinding.ItemTabBinding

/**
 * Tab switcher — Soul's tab grid: preview cards with favicon/thumbnail,
 * secret tabs dashed (badge), pinned section logic, close buttons,
 * long-press Pin/Unpin/Close, filters (All/Normal/Secret/Pinned).
 */
class TabSwitcherActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTabSwitcherBinding
    private var filter: String = "" // "", "normal", "secret", "pinned"
    private var items: List<TabInfo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTabSwitcherBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.switcherNewBtn.setOnClickListener {
            TabSession.host?.createTab(secret = false); finish()
        }
        binding.switcherSecretBtn.setOnClickListener {
            if (!RagoPrefs.bool("secretTabs", true)) {
                Toast.makeText(this, "Secret tabs are off (Settings → Tabs)", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            TabSession.host?.createTab(secret = true); finish()
        }
        binding.switcherCloseAllBtn.setOnClickListener {
            TabSession.host?.closeAllTabs(); finish()
        }
        binding.filterAll.setOnClickListener { filter = ""; refresh() }
        binding.filterNormal.setOnClickListener { filter = "normal"; refresh() }
        binding.filterSecret.setOnClickListener { filter = "secret"; refresh() }
        binding.filterPinned.setOnClickListener { filter = "pinned"; refresh() }
        refresh()
    }

    private fun refresh() {
        items = TabSession.snapshot().filter { tab ->
            when (filter) {
                "secret" -> tab.secret
                "pinned" -> tab.pinned
                "normal" -> !tab.secret
                else -> true
            }
        }.sortedByDescending { it.pinned }
        val secretCount = TabSession.tabs.count { it.secret }
        binding.switcherMeta.text = "${TabSession.tabs.size} tab(s)" +
            if (secretCount > 0) " · $secretCount secret" else ""
        binding.tabGrid.layoutManager = if (RagoPrefs.str("tabLayout", "grid") == "list")
            LinearLayoutManager(this) else GridLayoutManager(this, 2)
        binding.tabGrid.adapter = Adapter()
    }

    private inner class TabHolder(val bind: ItemTabBinding) : RecyclerView.ViewHolder(bind.root)

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val b = ItemTabBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return TabHolder(b)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val b = (holder as TabHolder).bind
            val tab = items[position]
            b.tabTitle.text = tab.title.ifBlank { "New tab" }
            b.tabHost.text = tab.host.ifBlank { "Home" }
            b.tabSecretBadge.visibility = if (tab.secret) View.VISIBLE else View.GONE
            b.tabPinnedBadge.visibility = if (tab.pinned) View.VISIBLE else View.GONE
            if (tab.thumb != null) b.tabThumb.setImageBitmap(tab.thumb)
            else b.tabThumb.setImageDrawable(null)
            val active = tab.id == TabSession.activeId
            b.root.strokeColor = if (active) 0xFF7C5CFF.toInt() else 0xFF26334D.toInt()
            b.root.setOnClickListener {
                TabSession.host?.activateTab(tab.id); finish()
            }
            b.root.setOnLongClickListener { anchor ->
                val live = TabSession.find(tab.id) ?: return@setOnLongClickListener true
                val popup = PopupMenu(this@TabSwitcherActivity, anchor)
                popup.menu.add(if (live.pinned) "Unpin tab" else "Pin tab").setOnMenuItemClickListener {
                    live.pinned = !live.pinned; refresh(); true
                }
                popup.menu.add("Close tab").setOnMenuItemClickListener {
                    TabSession.host?.closeTabById(tab.id); refresh(); true
                }
                popup.show()
                true
            }
            b.tabClose.setOnClickListener {
                TabSession.host?.closeTabById(tab.id); refresh()
            }
        }
    }
}
