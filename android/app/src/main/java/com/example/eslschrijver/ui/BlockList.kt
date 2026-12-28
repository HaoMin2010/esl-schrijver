package com.example.eslschrijver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.core.view.isInvisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.eslschrijver.R
import com.example.eslschrijver.ble.LedBlock
import com.example.eslschrijver.ble.LedProgram
import com.example.eslschrijver.databinding.ItemBlockBinding

fun LedBlock.label(context: Context): String = when (kind) {
    LedBlock.Kind.COLOR -> context.getString(R.string.block_color_value, context.ledColorName(color))
    LedBlock.Kind.OFF -> context.getString(R.string.block_off)
    LedBlock.Kind.WAIT -> context.getString(R.string.block_wait_value, amount / 4f)
    LedBlock.Kind.REPEAT -> context.getString(R.string.block_repeat_value, amount)
    LedBlock.Kind.END -> context.getString(R.string.block_end)
    LedBlock.Kind.MORSE -> context.getString(R.string.block_morse_value, text, context.ledColorName(color))
}

fun Context.ledColorName(color: Int): String = resources.getStringArray(R.array.led_colors)[color - 1]

/** Codeblokjes onder elkaar. Wat binnen Herhaal staat, springt in. */
class BlockList(
    list: RecyclerView,
    private val onEdit: (Int) -> Unit,
    private val onDelete: (Int) -> Unit,
    private val onOrder: (List<LedBlock>) -> Unit,
) {
    private var items = mutableListOf<LedBlock>()
    private var depths = emptyList<Int>()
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
            val next = items.toMutableList().apply { add(b, removeAt(a)) }
            // Een einde mag niet boven zijn eigen Herhaal komen.
            if (!LedProgram.isValid(next)) return false
            items = next
            adapter.notifyItemMoved(a, b)
            depths = LedProgram(blocks = items).depths()
            for (i in 0 until v.childCount) {
                val holder = v.getChildViewHolder(v.getChildAt(i)) as Holder
                depths.getOrNull(holder.bindingAdapterPosition)?.let(holder::indent)
            }
            return true
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(v: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(v, holder)
            dragging = false
            val order = items.toList()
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
    fun show(program: LedProgram) {
        if (dragging) return
        items = program.blocks.toMutableList()
        depths = program.depths()
        adapter.notifyDataSetChanged()
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = items.size

        @SuppressLint("ClickableViewAccessibility")
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val holder = Holder(ItemBlockBinding.inflate(LayoutInflater.from(parent.context), parent, false))
            fun at(action: (Int) -> Unit) = holder.bindingAdapterPosition.let { if (it >= 0) action(it) }
            holder.views.blockBody.setOnClickListener { at(onEdit) }
            holder.views.blockDelete.setOnClickListener { at(onDelete) }
            holder.views.blockGrip.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    dragging = true
                    touch.startDrag(holder)
                }
                false
            }
            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.views) {
            val block = items[position]
            val label = block.label(root.context)
            blockName.text = label
            blockDelete.contentDescription = root.context.getString(R.string.delete_block, label)
            blockDelete.isInvisible = block.kind == LedBlock.Kind.END
            val tint = when (block.kind) {
                LedBlock.Kind.COLOR, LedBlock.Kind.MORSE ->
                    if (block.color == LedBlock.RANDOM) Color.LTGRAY else ledRgb(block.color)
                LedBlock.Kind.OFF -> Color.BLACK
                LedBlock.Kind.WAIT -> root.context.getColor(R.color.outline)
                else -> root.context.getColor(R.color.red)
            }
            blockColor.backgroundTintList = ColorStateList.valueOf(tint)
            holder.indent(depths[position])
        }
    }

    private class Holder(val views: ItemBlockBinding) : RecyclerView.ViewHolder(views.root) {
        fun indent(depth: Int) = views.blockBody.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            marginStart = (depth.coerceAtMost(5) * 24 * itemView.resources.displayMetrics.density).toInt()
        }
    }
}
