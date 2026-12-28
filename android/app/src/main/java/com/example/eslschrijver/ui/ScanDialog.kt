package com.example.eslschrijver.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.eslschrijver.R
import com.example.eslschrijver.ble.FoundTag
import com.example.eslschrijver.ble.TagException
import com.example.eslschrijver.ble.TagManager
import com.example.eslschrijver.databinding.DialogScanBinding
import com.example.eslschrijver.databinding.ItemTagBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Lijst met gevonden tags, die tijdens het zoeken wordt bijgewerkt. */
class ScanDialog(private val activity: AppCompatActivity, private val tags: TagManager) {

    fun show() {
        val dialog = BottomSheetDialog(activity)
        val views = DialogScanBinding.inflate(activity.layoutInflater)
        val adapter = TagAdapter {
            dialog.dismiss()
            tags.pair(it)
        }
        views.tagList.layoutManager = LinearLayoutManager(activity)
        views.tagList.adapter = adapter
        dialog.setContentView(views.root)
        val scan = activity.lifecycleScope.launch {
            try {
                withTimeoutOrNull(30_000) { tags.scan().collect { adapter.add(it) } }
                views.scanText.setText(
                    if (adapter.itemCount == 0) R.string.scan_nothing else R.string.scan_finished
                )
            } catch (e: TagException) {
                views.scanText.text = e.message
            } catch (_: SecurityException) {
                views.scanText.setText(R.string.error_permission)
            }
            views.scanProgress.isVisible = false
        }
        dialog.setOnDismissListener { scan.cancel() }
        dialog.show()
    }

    private class TagAdapter(private val onClick: (FoundTag) -> Unit) : RecyclerView.Adapter<TagHolder>() {
        private val items = mutableListOf<FoundTag>()

        fun add(tag: FoundTag) {
            val at = items.indexOfFirst { it.device.address == tag.device.address }
            if (at < 0) {
                items += tag
                notifyItemInserted(items.lastIndex)
            } else {
                items[at] = tag
                notifyItemChanged(at, Unit)
            }
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            TagHolder(ItemTagBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: TagHolder, position: Int) {
            val tag = items[position]
            holder.views.tagName.text = tag.name
            holder.views.tagSignal.text = holder.itemView.context.getString(R.string.signal, tag.rssi)
            holder.itemView.setOnClickListener { onClick(tag) }
        }
    }

    private class TagHolder(val views: ItemTagBinding) : RecyclerView.ViewHolder(views.root)
}