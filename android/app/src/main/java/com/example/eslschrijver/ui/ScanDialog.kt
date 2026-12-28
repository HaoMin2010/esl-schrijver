package com.example.eslschrijver.ui

import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.eslschrijver.R
import com.example.eslschrijver.ble.FoundTag
import com.example.eslschrijver.ble.KnownTag
import com.example.eslschrijver.ble.TagException
import com.example.eslschrijver.ble.TagManager
import com.example.eslschrijver.databinding.DialogScanBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Lijst met gevonden tags om aan te vinken, die tijdens het zoeken wordt bijgewerkt. */
class ScanDialog(private val activity: AppCompatActivity, private val tags: TagManager) {

    fun show() {
        val dialog = BottomSheetDialog(activity)
        val views = DialogScanBinding.inflate(activity.layoutInflater)
        val known = tags.store.tags.value.associateBy { it.address }
        val adapter = TagAdapter(known) { count ->
            views.pairButton.isEnabled = count > 0
            views.pairButton.text =
                if (count > 1) activity.getString(R.string.pair_count, count) else activity.getString(R.string.pair)
        }
        views.pairButton.setOnClickListener {
            dialog.dismiss()
            tags.pair(adapter.chosen)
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

    private class TagAdapter(
        private val known: Map<String, KnownTag>,
        private val onChosen: (Int) -> Unit,
    ) : RecyclerView.Adapter<TagHolder>() {
        private val items = mutableListOf<FoundTag>()
        private val checked = mutableSetOf<String>()

        val chosen get() = items.filter { it.device.address in checked }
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

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = TagHolder(parent)

        override fun onBindViewHolder(holder: TagHolder, position: Int) = with(holder.views) {
            val tag = items[position]
            val address = tag.device.address
            val old = known[address]
            tagName.text = old?.label ?: tag.name
            tagDetail.text = if (old == null) {
                root.context.getString(R.string.signal, tag.rssi)
            } else {
                root.context.getString(R.string.signal_known, tag.name, tag.rssi)
            }
            tagMenu.isVisible = false
            tagCheck.isChecked = address in checked
            root.setOnClickListener {
                if (!checked.remove(address)) checked += address
                tagCheck.isChecked = address in checked
                onChosen(checked.size)
            }
        }
    }
}