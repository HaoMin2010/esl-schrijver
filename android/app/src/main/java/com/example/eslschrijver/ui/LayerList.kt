package com.example.eslschrijver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.eslschrijver.R
import com.example.eslschrijver.databinding.ItemLayerBinding
import com.example.eslschrijver.design.Part

fun Part.label(context: Context): String {
    if (kind == Part.STICKER) return context.resources.getStringArray(R.array.stickers)[sticker]
    // De inhoud van een code kan een wifi-wachtwoord zijn en blijft daarom uit de lijst.
    if (kind == Part.CODE) return context.resources.getStringArray(R.array.code_kinds)[code]
    val kindName = context.resources.getStringArray(R.array.part_kinds)[kind]
    val firstLine = text.trim().lineSequence().first()
    return if (firstLine.isEmpty()) kindName else context.getString(R.string.text_label, firstLine)
}

/** Lijst met onderdelen, voorste bovenaan. Slepen aan het greepje verandert de volgorde. */
class LayerList(
    list: RecyclerView,
    private val onSelect: (Int) -> Unit,
    private val onOrder: (backToFront: List<Int>) -> Unit,
) {
    private val items = mutableListOf<Part>()
    private var selectedId: Int? = null
    private var dragging = false
    private val adapter = Adapter()

    private val touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0,
    ) {
        override fun isLongPressDragEnabled() = false

        override fun onMove(v: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
            val a = from.bindingAdapterPosition
            val b = to.bindingAdapterPosition
            if (a < 0 || b < 0) return false
            items.add(b, items.removeAt(a))
            adapter.notifyItemMoved(a, b)
            return true
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(v: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(v, holder)
            dragging = false
            val order = items.map { it.id }.reversed()
            v.post { onOrder(order) }
        }
    })

    init {
        list.layoutManager = LinearLayoutManager(list.context)
        list.adapter = adapter
        list.itemAnimator = null
        touch.attachToRecyclerView(list)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun show(parts: List<Part>, selected: Int?) {
        val next = parts.reversed()
        if (dragging || (next == items && selected == selectedId)) return
        // Alleen plaats of maat gewijzigd: dan ziet de lijst er hetzelfde uit.
        val same = selected == selectedId && next.map(::lookOf) == items.map(::lookOf)
        items.clear()
        items += next
        selectedId = selected
        if (!same) adapter.notifyDataSetChanged()
    }

    private fun lookOf(part: Part) = listOf(part.id, part.kind, part.text, part.locked, part.group)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = items.size

        @SuppressLint("ClickableViewAccessibility")
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val holder = Holder(ItemLayerBinding.inflate(LayoutInflater.from(parent.context), parent, false))
            holder.itemView.setOnClickListener {
                items.getOrNull(holder.bindingAdapterPosition)?.let { onSelect(it.id) }
            }
            holder.views.layerGrip.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    dragging = true
                    touch.startDrag(holder)
                }
                false
            }
            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val part = items[position]
            val context = holder.itemView.context
            holder.views.layerName.text = listOfNotNull(
                part.label(context),
                context.getString(R.string.layer_group, part.group).takeIf { part.group != 0 },
                context.getString(R.string.layer_locked).takeIf { part.locked },
            ).joinToString()
            holder.itemView.isSelected = part.id == selectedId
            holder.itemView.setBackgroundResource(if (part.id == selectedId) R.color.layer_selected else 0)
        }
    }

    private class Holder(val views: ItemLayerBinding) : RecyclerView.ViewHolder(views.root)
}