package com.example.eslschrijver.ui

import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.eslschrijver.R
import com.example.eslschrijver.ble.BluetoothGate
import com.example.eslschrijver.databinding.ActivityDesignsBinding
import com.example.eslschrijver.databinding.ItemDesignBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

class DesignsActivity : AppCompatActivity() {

    private lateinit var views: ActivityDesignsBinding
    private val model: DesignsViewModel by viewModels()
    private val gate = BluetoothGate(this)

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::import)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        views = ActivityDesignsBinding.inflate(layoutInflater)
        setContentView(views.root)
        ViewCompat.setOnApplyWindowInsetsListener(views.main) { v, insets ->
            val space = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(space.left, space.top, space.right, space.bottom)
            insets
        }
        views.toolbar.setNavigationOnClickListener { finish() }
        if (model.advanced) {
            views.toolbar.inflateMenu(R.menu.designs)
            views.toolbar.setOnMenuItemClickListener {
                pickFile.launch(arrayOf("*/*"))
                true
            }
        }
        views.status.retryButton.setOnClickListener { gate.run(model.tags::retry) }
        val adapter = DesignAdapter(::open, ::showMenu)
        views.designList.layoutManager = LinearLayoutManager(this)
        views.designList.adapter = adapter

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.items.collect {
                        adapter.submitList(it.orEmpty())
                        views.emptyText.isVisible = it?.isEmpty() == true
                    }
                }
                launch { model.tags.state.collect { views.status.show(it) } }
                launch {
                    model.messages.collect { Snackbar.make(views.main, it, Snackbar.LENGTH_LONG).show() }
                }
            }
        }
    }

    private fun open(item: DesignsViewModel.Item) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_ID, item.id))
        finish()
    }

    private fun showMenu(anchor: View, item: DesignsViewModel.Item) {
        PopupMenu(this, anchor).apply {
            inflate(R.menu.design)
            menu.findItem(R.id.action_share_file).isVisible = model.advanced
            menu.findItem(R.id.action_share_picture).isVisible = model.advanced
            setOnMenuItemClickListener {
                when (it.itemId) {
                    R.id.action_send -> gate.run { model.send(item) }
                    R.id.action_rename -> askName(R.string.rename, item.design.name, R.string.save) { name ->
                        model.rename(item.id, name)
                    }
                    R.id.action_duplicate -> model.duplicate(item)
                    R.id.action_share_file -> model.share(item, asPicture = false, ::share)
                    R.id.action_share_picture -> model.share(item, asPicture = true, ::share)
                    R.id.action_delete -> confirmDelete(item)
                }
                true
            }
            show()
        }
    }

    private fun share(uri: Uri, type: String) {
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // De app die kiest, heeft de toestemming ook nodig voor een voorbeeld.
        send.clipData = ClipData.newRawUri(null, uri)
        startActivity(Intent.createChooser(send, null))
    }

    private fun confirmDelete(item: DesignsViewModel.Item) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_title)
            .setMessage(getString(R.string.delete_text, item.design.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> model.delete(item.id) }
            .show()
    }

    private class DesignAdapter(
        private val onOpen: (DesignsViewModel.Item) -> Unit,
        private val onMenu: (View, DesignsViewModel.Item) -> Unit,
    ) : ListAdapter<DesignsViewModel.Item, DesignHolder>(Diff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            DesignHolder(ItemDesignBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: DesignHolder, position: Int) = with(holder.views) {
            val item = getItem(position)
            designName.text = item.design.name
            thumbnail.setImageDrawable(
                BitmapDrawable(root.resources, item.thumbnail).apply { isFilterBitmap = true }
            )
            menuButton.contentDescription = root.context.getString(R.string.more_options, item.design.name)
            menuButton.setOnClickListener { onMenu(it, item) }
            root.setOnClickListener { onOpen(item) }
        }
    }

    private class DesignHolder(val views: ItemDesignBinding) : RecyclerView.ViewHolder(views.root)

    private object Diff : DiffUtil.ItemCallback<DesignsViewModel.Item>() {
        override fun areItemsTheSame(a: DesignsViewModel.Item, b: DesignsViewModel.Item) = a.id == b.id
        override fun areContentsTheSame(a: DesignsViewModel.Item, b: DesignsViewModel.Item) =
            a.design == b.design && a.thumbnail.sameAs(b.thumbnail)
    }

    companion object {
        const val EXTRA_ID = "design_id"
    }
}