package com.example.eslschrijver.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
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
import java.io.File
import java.io.IOException

class DesignsViewModel(app: Application) : AndroidViewModel(app) {

    data class Item(val design: Design, val thumbnail: Bitmap) {
        val id get() = design.id!!
    }

    private val esl = app as EslApp
    private val store = esl.designs
    val tags = esl.tags

    val advanced = app.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("advanced", false)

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

    fun import(uri: Uri) = change(R.string.error_import) {
        val input = esl.contentResolver.openInputStream(uri) ?: throw IOException("Niet te openen")
        input.use(store::import)
    }

    /** Zet het ontwerp klaar als bestand of als plaatje en geeft het door aan [onReady]. */
    fun share(item: Item, asPicture: Boolean, onReady: (Uri, type: String) -> Unit) {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                try {
                    val folder = File(esl.cacheDir, "shared").apply { mkdirs() }
                    folder.listFiles()?.forEach { it.delete() }
                    val name = item.design.name.filter { it.isLetterOrDigit() || it in " -_" }.trim().take(40)
                        .ifEmpty { "Ontwerp" }
                    val file = File(folder, name + if (asPicture) ".png" else FILE_TYPE)
                    file.outputStream().use { out ->
                        if (asPicture) {
                            // Vier keer zo groot, zodat elke pixel van de tag scherp blijft.
                            val b = item.thumbnail
                            Bitmap.createScaledBitmap(b, b.width * 4, b.height * 4, false)
                                .compress(Bitmap.CompressFormat.PNG, 100, out)
                        } else {
                            store.export(item.id, out)
                        }
                    }
                    FileProvider.getUriForFile(esl, "${esl.packageName}.files", file)
                } catch (_: IOException) {
                    null
                }
            }
            if (uri == null) _messages.send(R.string.error_share)
            else onReady(uri, if (asPicture) "image/png" else "application/octet-stream")
        }
    }

    fun send(item: Item) {
        viewModelScope.launch {
            val (photo, pictures) = withContext(Dispatchers.IO) {
                store.loadPhoto(item.id) to store.loadPictures(item.design)
            }
            tags.sendImage(esl.slot) { DesignRenderer.encode(it, item.design, photo, pictures) }
        }
    }

    private fun change(error: Int = R.string.error_save, action: () -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    action()
                    true
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                } catch (_: IllegalArgumentException) {
                    // Een kapot zipbestand.
                    false
                }
            }
            if (!ok) _messages.send(error)
            _items.value = withContext(Dispatchers.IO) {
                store.list().map {
                    Item(it, DesignRenderer.render(it, store.loadPhoto(it.id!!), store.loadPictures(it)).bitmap)
                }
            }
        }
    }

    private companion object {
        const val FILE_TYPE = ".eslontwerp"
    }
}