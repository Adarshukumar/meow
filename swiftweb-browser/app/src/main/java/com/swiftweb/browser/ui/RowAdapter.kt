package com.swiftweb.browser.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.swiftweb.browser.R

/** Shared text-row adapter for bookmarks and history. */
class RowAdapter(
    private val onOpen: (Row) -> Unit,
    private val onLongPress: (Row) -> Unit,
    private val onDelete: (Row) -> Unit
) : RecyclerView.Adapter<RowAdapter.VH>() {

    data class Row(val id: Long, val title: String, val url: String)

    private var rows: List<Row> = emptyList()

    fun submit(list: List<Row>) {
        rows = list
        notifyDataSetChanged()
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.titleText)
        val sub: TextView = view.findViewById(R.id.subText)
        val close: ImageButton = view.findViewById(R.id.closeBtn)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_text, parent, false))

    override fun getItemCount(): Int = rows.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = rows[position]
        holder.title.text = row.title
        holder.sub.text = row.url
        holder.itemView.setOnClickListener { onOpen(row) }
        holder.itemView.setOnLongClickListener {
            onLongPress(row)
            true
        }
        holder.close.setOnClickListener { onDelete(row) }
    }
}
