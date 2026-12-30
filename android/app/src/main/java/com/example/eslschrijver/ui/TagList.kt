package com.example.eslschrijver.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.PopupMenu
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.eslschrijver.R
import com.example.eslschrijver.ble.KnownTag
import com.example.eslschrijver.ble.TagProgress
import com.example.eslschrijver.ble.TagStore
import com.example.eslschrijver.databinding.ItemTagBinding
import com.example.eslschrijver.design.Format
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class TagHolder(val views: ItemTagBinding) : RecyclerView.ViewHolder(views.root) {
    constructor(parent: ViewGroup) :
        this(ItemTagBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    init {
        // De hele rij is het vinkje; zo leest een schermlezer hem ook voor.
        ViewCompat.setAccessibilityDelegate(itemView, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = CheckBox::class.java.name
                info.isCheckable = true
                @Suppress("DEPRECATION")
                info.isChecked = views.tagCheck.isChecked
            }
        })
    }
}

/** De gekoppelde tags op het hoofdscherm, met vinkje, voortgang en een menu. */
class TagList(private val activity: AppCompatActivity, list: RecyclerView, private val store: TagStore) {

    private data class Row(val tag: KnownTag, val progress: TagProgress?, val enabled: Boolean)

    private val adapter = Adapter()

    init {
        list.layoutManager = LinearLayoutManager(activity)
        list.adapter = adapter
        list.itemAnimator = null
    }

    fun show(tags: List<KnownTag>, progress: Map<String, TagProgress>, enabled: Boolean) =
        adapter.submitList(tags.map { Row(it, progress[it.address], enabled) })

    private fun showMenu(anchor: View, tag: KnownTag) {
        PopupMenu(activity, anchor).apply {
            inflate(R.menu.tag)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    R.id.action_rename_tag -> activity.askName(R.string.rename, tag.label, R.string.save) { name ->
                        store.rename(tag.address, name)
                    }
                    R.id.action_remove_tag -> confirmRemove(tag)
                }
                true
            }
            show()
        }
    }

    private fun confirmRemove(tag: KnownTag) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.remove_tag_title)
            .setMessage(activity.getString(R.string.remove_tag_text, tag.label))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.remove_tag) { _, _ -> store.remove(tag.address) }
            .show()
    }

    private inner class Adapter : ListAdapter<Row, TagHolder>(Diff) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = TagHolder(parent)

        override fun onBindViewHolder(holder: TagHolder, position: Int) = with(holder.views) {
            val (tag, progress, enabled) = getItem(position)
            tagName.text = tag.label
            tagDetail.text = listOfNotNull(
                tag.code.takeIf { tag.name.isNotEmpty() },
                activity.getString(R.string.format_large).takeIf { tag.format == Format.LARGE },
                progress?.text,
            ).joinToString(" · ")
            tagDetail.visibility = if (tagDetail.text.isEmpty()) View.GONE else View.VISIBLE
            tagDetail.setTextColor(
                activity.getColor(
                    if (progress?.kind == TagProgress.Kind.FAILED) R.color.red_light else R.color.text_secondary
                )
            )
            tagCheck.isChecked = tag.selected
            tagCheck.isEnabled = enabled
            root.isEnabled = enabled
            root.setOnClickListener { store.select(tag.address, !tag.selected) }
            tagMenu.isEnabled = enabled
            tagMenu.contentDescription = activity.getString(R.string.more_options, tag.label)
            tagMenu.setOnClickListener { showMenu(it, tag) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<Row>() {
        override fun areItemsTheSame(a: Row, b: Row) = a.tag.address == b.tag.address
        override fun areContentsTheSame(a: Row, b: Row) = a == b
        override fun getChangePayload(a: Row, b: Row) = Unit
    }
}