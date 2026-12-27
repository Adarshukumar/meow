package app.rago.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.rago.browser.databinding.ActivityHomeBinding
import com.google.android.material.card.MaterialCardView
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * RAGO home surface — Soul's start page structure:
 * greeting → search → quick access → light/dark bookmark + search widgets →
 * top stories (RSS) → continue row. All data is live (DB + network).
 */
class HomeController(
    private val activity: AppCompatActivity,
    private val db: RagoDb,
    private val callbacks: Callbacks
) {

    interface Callbacks {
        fun openUrl(url: String, newTab: Boolean)
        fun toast(message: String)
    }

    private var binding: ActivityHomeBinding? = null
    private var editingQuick = false
    private var newsJobRunning = false

    fun attach(container: ViewGroup): View {
        val b = ActivityHomeBinding.inflate(LayoutInflater.from(activity), container, true)
        binding = b
        wire(b)
        refresh()
        return b.root
    }

    private fun wire(b: ActivityHomeBinding) {
        b.homeSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO
            ) {
                val q = b.homeSearch.text.toString().trim()
                if (q.isNotEmpty()) callbacks.openUrl(q, true)
                true
            } else false
        }
        b.widgetSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                val q = b.widgetSearch.text.toString().trim()
                if (q.isNotEmpty()) callbacks.openUrl(q, true)
                true
            } else false
        }
        b.editQuickBtn.setOnClickListener {
            editingQuick = !editingQuick
            b.editQuickBtn.text = if (editingQuick) "Done" else "Edit"
            renderQuick(b)
        }
        b.newsRefreshBtn.setOnClickListener {
            newsJobRunning = false
            renderNews(b, force = true)
            callbacks.toast("Refreshing headlines…")
        }
        wirePullRefresh(b)
    }

    private fun wirePullRefresh(b: ActivityHomeBinding) {
        var startY = 0f
        b.homeScroll.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> startY = ev.y
                MotionEvent.ACTION_UP -> {
                    val dy = ev.y - startY
                    if (RagoPrefs.bool("gestures", true) && RagoPrefs.bool("pullRefresh", true) &&
                        dy > 110 && b.homeScroll.scrollY == 0) {
                        newsJobRunning = false
                        refresh()
                        callbacks.toast("Refreshed")
                    }
                }
            }
            false
        }
    }

    fun refresh() {
        val b = binding ?: return
        renderGreeting(b)
        renderChips(b)
        renderQuick(b)
        renderWidgets(b)
        renderContinue(b)
        if (RagoPrefs.bool("newsEnabled", true)) renderNews(b, force = false)
    }

    private fun renderGreeting(b: ActivityHomeBinding) {
        if (!RagoPrefs.bool("homeGreeting", true)) {
            b.homeGreeting.text = "RAGO"
            return
        }
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        b.homeGreeting.text = when {
            h < 5 -> "Still up?"
            h < 12 -> "Good morning"
            h < 18 -> "Good afternoon"
            else -> "Good evening"
        }
    }

    private fun renderChips(b: ActivityHomeBinding) {
        b.heroChips.removeAllViews()
        val chips = listOf(
            "Trending" to "trending news today",
            "Videos" to "watch videos",
            "How-to" to "how to guides",
            "Images" to "beautiful wallpapers",
            "Music" to "new music releases"
        )
        chips.forEach { (label, query) ->
            val chip = TextView(activity).apply {
                text = label
                textSize = 12f
                setTextColor(0xFFEEF2FF.toInt())
                background = activity.getDrawable(R.drawable.chip_bg)
                setPadding(28, 10, 28, 10)
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.marginEnd = 16
                layoutParams = lp
                setOnClickListener { callbacks.openUrl(query, true) }
            }
            b.heroChips.addView(chip)
        }
    }

    /* ── Quick access ───────────────────────────────────────────── */
    private fun renderQuick(b: ActivityHomeBinding) {
        if (!RagoPrefs.bool("quickAccess", true)) {
            b.quickGrid.visibility = View.GONE
            return
        }
        b.quickGrid.visibility = View.VISIBLE
        val items = RagoPrefs.quickAccess()
        b.quickGrid.layoutManager = GridLayoutManager(activity, 4)
        b.quickGrid.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount(): Int = items.size + 1

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
                object : RecyclerView.ViewHolder(tileView(parent)) {}

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val root = holder.itemView as LinearLayout
                val icon = root.getChildAt(0) as FrameLayout
                val favImg = icon.getChildAt(0) as ImageView
                val del = icon.getChildAt(1) as TextView
                val label = root.getChildAt(1) as TextView
                if (position < items.size) {
                    val (name, url) = items[position]
                    label.text = name
                    icon.findViewWithTag<TextView>("plus")?.let { icon.removeView(it) }
                    favImg.visibility = View.VISIBLE
                    FaviconLoader.load(activity, url, favImg)
                    del.visibility = if (editingQuick) View.VISIBLE else View.GONE
                    root.setOnClickListener { if (!editingQuick) callbacks.openUrl(url, true) }
                    root.setOnLongClickListener {
                        if (!editingQuick) {
                            callbacks.toast("Tap Edit (top right) to remove tiles")
                        }
                        true
                    }
                    del.setOnClickListener {
                        val list = RagoPrefs.quickAccess()
                        if (position < list.size) {
                            val removed = list.removeAt(position)
                            RagoPrefs.setQuickAccess(list)
                            callbacks.toast("Removed ${removed.first}")
                            renderQuick(b)
                        }
                    }
                } else {
                    label.text = "Add"
                    favImg.visibility = View.GONE
                    if (icon.findViewWithTag<TextView>("plus") == null) {
                        val plus = TextView(activity).apply {
                            tag = "plus"
                            text = "＋"; textSize = 24f; setTextColor(0xFF9AA7C2.toInt())
                            gravity = Gravity.CENTER
                            layoutParams = FrameLayout.LayoutParams(-1, -1)
                        }
                        icon.addView(plus)
                    }
                    del.visibility = View.GONE
                    root.setOnClickListener { promptAddQuick(b) }
                }
            }
        }
    }

    private fun tileView(parent: ViewGroup): View {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(10, 14, 10, 10)
            layoutParams = RecyclerView.LayoutParams(-1, -2)
        }
        val icon = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(112, 112)
            background = activity.getDrawable(R.drawable.chip_bg)
        }
        val favImg = ImageView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val del = TextView(activity).apply {
            text = "✕"; textSize = 12f; setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setBackgroundColor(0xFFFB7185.toInt())
            layoutParams = FrameLayout.LayoutParams(52, 52, Gravity.TOP or Gravity.END)
            visibility = View.GONE
        }
        icon.addView(favImg); icon.addView(del)
        val label = TextView(activity).apply {
            textSize = 11f; setTextColor(0xFF9AA7C2.toInt()); maxLines = 1
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
        }
        root.addView(icon); root.addView(label)
        return root
    }

    private fun clearFrame(frame: FrameLayout) {
        frame.removeAllViews()
    }

    private fun promptAddQuick(b: ActivityHomeBinding) {
        val urlInput = EditText(activity).apply { hint = "URL (https://…)" }
        val nameInput = EditText(activity).apply { hint = "Name" }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 0)
            addView(nameInput); addView(urlInput)
        }
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle("Add quick access tile")
            .setView(box)
            .setPositiveButton("Add") { _, _ ->
                val url = urlInput.text.toString().trim()
                if (url.isEmpty()) return@setPositiveButton
                val full = if (url.startsWith("http")) url else "https://$url"
                val name = nameInput.text.toString().trim().ifBlank { RagoLinks.hostOf(full) }
                val list = RagoPrefs.quickAccess()
                list.add(name to full)
                RagoPrefs.setQuickAccess(list)
                renderQuick(b)
                callbacks.toast("Added $name")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /* ── Widgets ────────────────────────────────────────────────── */
    private fun renderWidgets(b: ActivityHomeBinding) {
        val show = RagoPrefs.bool("homeWidgets", true)
        val visibility = if (show) View.VISIBLE else View.GONE
        b.widgetLight.visibility = visibility
        b.widgetDark.visibility = visibility
        if (!show) return
        val books = db.bookmarks().take(5)
        fillWidget(b.widgetListLight, books, light = true)
        fillWidget(b.widgetListDark, books, light = false)
    }

    private fun fillWidget(container: LinearLayout, books: List<Bookmark>, light: Boolean) {
        container.removeAllViews()
        val textColor = if (light) 0xFF14202E.toInt() else 0xFFE8EEFF.toInt()
        if (books.isEmpty()) {
            container.addView(TextView(activity).apply {
                text = "No bookmarks yet — tap ☆ on any page."; textSize = 12f; setTextColor(textColor)
            })
            return
        }
        books.forEach { bm ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(6, 12, 6, 12)
                isClickable = true
                setOnClickListener { callbacks.openUrl(bm.url, true) }
            }
            val icon = ImageView(activity).apply { layoutParams = LinearLayout.LayoutParams(44, 44) }
            FaviconLoader.load(activity, bm.url, icon)
            val name = TextView(activity).apply {
                text = bm.name.ifBlank { RagoLinks.hostOf(bm.url) }
                textSize = 13f; setTextColor(textColor); maxLines = 1
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { marginStart = 18 }
            }
            row.addView(icon); row.addView(name)
            container.addView(row)
        }
    }

    /* ── News ───────────────────────────────────────────────────── */
    private fun renderNews(b: ActivityHomeBinding, force: Boolean) {
        if (newsJobRunning && !force) return
        newsJobRunning = true
        b.newsGrid.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(activity)
        b.newsGrid.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = 3
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val card = MaterialCardView(activity).apply {
                    layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 20) }
                    radius = 40f
                    setCardBackgroundColor(0xFF161E31.toInt())
                    val inner = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(36, 30, 36, 30)
                    }
                    addView(inner)
                }
                return object : RecyclerView.ViewHolder(card) {}
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val inner = (holder.itemView as MaterialCardView).getChildAt(0) as LinearLayout
                inner.removeAllViews()
                inner.addView(TextView(activity).apply {
                    text = "Loading headlines…"; setTextColor(0xFF66738D.toInt()); textSize = 13f
                })
            }
        }
        NewsFeed.fetch(RagoPrefs.str("newsFeed", "https://feeds.bbci.com/news/world/rss.xml")) { items ->
            newsJobRunning = false
            val bb = binding ?: return@fetch
            bb.newsGrid.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = items.size
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                    val card = MaterialCardView(activity).apply {
                        layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 20) }
                        radius = 40f
                        setCardBackgroundColor(0xFF161E31.toInt())
                    }
                    val inner = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(36, 30, 36, 30)
                    }
                    card.addView(inner)
                    return object : RecyclerView.ViewHolder(card) {}
                }
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                    val item = items[position]
                    val inner = ((holder.itemView as MaterialCardView).getChildAt(0) as LinearLayout).apply { removeAllViews() }
                    inner.addView(TextView(activity).apply {
                        text = item.title; textSize = 15f
                        setTextColor(0xFFEEF2FF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                    if (item.desc.isNotBlank()) inner.addView(TextView(activity).apply {
                        text = item.desc; textSize = 12.5f; setTextColor(0xFF9AA7C2.toInt())
                        maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10 }
                    })
                    if (item.date.isNotBlank()) inner.addView(TextView(activity).apply {
                        text = item.date; textSize = 11f; setTextColor(0xFF66738D.toInt())
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 }
                    })
                    holder.itemView.setOnClickListener {
                        if (item.link.isNotBlank()) callbacks.openUrl(item.link, true)
                    }
                }
            }
            if (items.isEmpty()) callbacks.toast("No stories right now — hit Refresh")
        }
    }

    /* ── Continue row ───────────────────────────────────────────── */
    private fun renderContinue(b: ActivityHomeBinding) {
        b.continueRow.removeAllViews()
        val hist = db.history(limit = 10)
        if (hist.isEmpty()) {
            b.continueRow.addView(TextView(activity).apply {
                text = "Pages you visit will appear here."
                setTextColor(0xFF66738D.toInt()); textSize = 13f
            })
            return
        }
        hist.forEach { h ->
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = activity.getDrawable(R.drawable.chip_bg)
                setPadding(28, 22, 28, 22)
                layoutParams = LinearLayout.LayoutParams(420, -2).apply { marginEnd = 20 }
                isClickable = true
                setOnClickListener { callbacks.openUrl(h.url, true) }
            }
            val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val icon = ImageView(activity).apply { layoutParams = LinearLayout.LayoutParams(40, 40) }
            FaviconLoader.load(activity, h.url, icon)
            head.addView(icon)
            head.addView(TextView(activity).apply {
                text = RagoLinks.hostOf(h.url); textSize = 13f
                setTextColor(0xFFEEF2FF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { marginStart = 14 }
                maxLines = 1
            })
            card.addView(head)
            card.addView(TextView(activity).apply {
                text = h.title.ifBlank { h.url }; textSize = 12f; setTextColor(0xFF9AA7C2.toInt())
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 }
            })
            card.addView(TextView(activity).apply {
                text = agoLabel(h.ts); textSize = 11f; setTextColor(0xFF66738D.toInt())
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6 }
            })
            b.continueRow.addView(card)
        }
    }

    private fun agoLabel(ts: Long): String {
        val s = (System.currentTimeMillis() - ts) / 1000
        return when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60}m ago"
            s < 86400 -> "${s / 3600}h ago"
            else -> "${s / 86400}d ago"
        }
    }
}

/** Favicon loading with an in-memory cache (threaded fetch, rounded tiles). */
object FaviconLoader {
    private val cache = mutableMapOf<String, Bitmap?>()
    private val io = Executors.newCachedThreadPool { r -> Thread(r, "rago-favicon").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    fun load(activity: AppCompatActivity, url: String, into: ImageView) {
        val host = RagoLinks.hostOf(url)
        if (host.isEmpty()) return
        synchronized(cache) { cache[host] }?.let { bmp ->
            if (bmp != null) into.setImageBitmap(bmp)
            return
        }
        io.execute {
            val bmp = try {
                val conn = (URL("https://www.google.com/s2/favicons?domain=$host&sz=64").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 8000
                }
                val bytes = BufferedInputStream(conn.inputStream).use { it.readBytes() }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { round(it) }
            } catch (_: Exception) { null }
            synchronized(cache) { cache[host] = bmp }
            if (bmp != null) main.post { try { into.setImageBitmap(bmp) } catch (_: Exception) { } }
        }
    }

    private fun round(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawOval(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(src, Rect(0, 0, src.width, src.height), Rect(0, 0, out.width, out.height), paint)
        return out
    }
}

data class NewsItem(val title: String, val link: String, val date: String, val desc: String)

/** Minimal RSS/Atom reader (XmlPullParser) — same feeds the web build shows. */
object NewsFeed {

    fun fetch(feedUrl: String, cb: (List<NewsItem>) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        Thread {
            val items = try { parse(feedUrl) } catch (_: Exception) { emptyList() }
            main.post { cb(items) }
        }.apply { name = "rago-news"; isDaemon = true }.start()
    }

    private fun parse(feedUrl: String): List<NewsItem> {
        val conn = (URL(feedUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000; readTimeout = 20000
            setRequestProperty("User-Agent", "RAGO-Android")
        }
        val parser = org.xmlpull.v1.XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
        val out = mutableListOf<NewsItem>()
        conn.inputStream.use { input ->
            parser.setInput(input, "UTF-8")
            var cur: MutableMap<String, String>? = null
            var tag = ""
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT && out.size < 30) {
                when (ev) {
                    XmlPullParser.START_TAG -> {
                        tag = parser.name.lowercase()
                        if (tag == "item" || tag == "entry") cur = mutableMapOf()
                        if (tag == "link" && cur != null) {
                            val href = parser.getAttributeValue(null, "href")
                            if (!href.isNullOrBlank()) cur["link"] = href
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val t = parser.text?.trim().orEmpty()
                        val c = cur
                        if (c != null && t.isNotEmpty()) {
                            when (tag) {
                                "title" -> c["title"] = t
                                "link" -> if (c["link"].isNullOrBlank()) c["link"] = t
                                "pubdate", "published", "updated" -> c["date"] = t
                                "description", "summary" -> c["desc"] = t
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = parser.name.lowercase()
                        if ((name == "item" || name == "entry") && cur != null) {
                            val c = cur!!
                            out.add(NewsItem(
                                c["title"]?.replace(Regex("<[^>]+>"), "") ?: "",
                                c["link"] ?: "",
                                c["date"] ?: "",
                                (c["desc"] ?: "").replace(Regex("<[^>]+>"), "").take(240)
                            ))
                            cur = null
                        }
                        tag = ""
                    }
                }
                ev = parser.next()
            }
        }
        return out
    }
}
