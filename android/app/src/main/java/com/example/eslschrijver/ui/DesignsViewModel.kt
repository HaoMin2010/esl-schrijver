package com.example.eslschrijver.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.eslschrijver.EslApp
import com.example.eslschrijver.R
import com.example.eslschrijver.design.Design
import com.example.eslschrijver.design.DesignRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class DesignsViewModel(app: Application) : AndroidViewModel(app) {

    data class Item(val design: Design, val thumbnail: Bitmap) {
        val id get() = design.id!!
    }

    private val esl = app as EslApp
    private val store = esl.designs
    val tags = esl.tags

    /** null zolang de lijst nog geladen wordt. */
    private val _items = MutableStateFlow<List<Item>?>(null)
    val items: StateFlow<List<Item>?> = _items

    private val _messages = Channel<Int>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    init {
        change { }
    }

    fun rename(id: String, name: String) = change { store.rename(id, name) }

    fun duplicate(item: Item) = change {
        store.duplicate(item.id, esl.getString(R.string.copy_name, item.design.name))
    }

    fun delete(id: String) = change { store.delete(id) }

    fun send(item: Item) {
        viewModelScope.launch {
            val image = withContext(Dispatchers.IO) {
                DesignRenderer.encode(item.design, store.loadPhoto(item.id))
            }
            tags.sendImage(image)
        }
    }

    private fun change(action: () -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    action()
                    true
                } catch (_: IOException) {
                    false
                }
            }
            if (!ok) _messages.send(R.string.error_save)
            _items.value = withContext(Dispatchers.IO) {
                store.list().map { Item(it, DesignRenderer.render(it, store.loadPhoto(it.id!!)).bitmap) }
            }
        }
    }
}