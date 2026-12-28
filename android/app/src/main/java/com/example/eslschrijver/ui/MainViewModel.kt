package com.example.eslschrijver.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.eslschrijver.EslApp
import com.example.eslschrijver.R
import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Design
import com.example.eslschrijver.design.DesignRenderer
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PartGeometry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.max

class MainViewModel(app: Application) : AndroidViewModel(app) {

    data class Screen(
        val design: Design,
        val hasPhoto: Boolean,
        val preview: Bitmap,
        val ink: Map<Int, Box>,
        val overflow: Set<Int>,
        val selected: Part?,
        val canUndo: Boolean,
    )

    private class Step(val design: Design, val photo: Bitmap?)

    private val esl = app as EslApp
    val tags = esl.tags

    private var photo: Bitmap? = null
    private var savedDesign = Design()
    private var savedPhoto: Bitmap? = null
    private var selectedId: Int? = null

    private val history = ArrayDeque<Step>()
    private var lastGroup: String? = null
    private var lastEdit = 0L

    /** Onderdelen voor en na de laatste kwartslag, om zonder verlies terug te kunnen draaien. */
    private var beforeTurn: List<Part> = emptyList()
    private var afterTurn: List<Part>? = null

    private val _screen = MutableStateFlow(draw(Design()))
    val screen: StateFlow<Screen> = _screen

    private val _messages = Channel<Int>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    val hasUnsavedChanges get() = _screen.value.design != savedDesign || photo !== savedPhoto

    /** Opeenvolgende wijzigingen met dezelfde [group] tellen samen als een stap. */
    fun edit(group: String? = null, change: (Design) -> Design) {
        val current = _screen.value.design
        val next = change(current)
        if (next == current) return
        remember(group)
        _screen.value = draw(next)
    }

    private fun remember(group: String? = null) {
        val now = SystemClock.elapsedRealtime()
        if (group == null || group != lastGroup || now - lastEdit > 1_500) {
            history.addLast(Step(_screen.value.design, photo))
            if (history.size > MAX_STEPS) history.removeFirst()
        }
        lastGroup = group
        lastEdit = now
    }

    fun undo() {
        val step = history.removeLastOrNull() ?: return
        val current = _screen.value.design
        photo = step.photo
        lastGroup = null
        _screen.value = draw(step.design.copy(id = current.id, name = current.name))
    }

    private fun clearHistory() {
        history.clear()
        lastGroup = null
        selectedId = null
    }

    fun select(id: Int?) {
        selectedId = id
        lastGroup = null
        _screen.value = draw(_screen.value.design)
    }

    /** Wijzigt het gekozen onderdeel. */
    fun editPart(group: String? = null, change: (Part) -> Part) {
        val id = selectedId ?: return
        edit(group?.let { "$it$id" }) { d -> d.copy(parts = d.parts.map { if (it.id == id) change(it) else it }) }
    }

    fun place(id: Int, box: Box, gesture: Int) = edit("sleep$gesture") { d ->
        d.copy(parts = d.parts.map { if (it.id == id) it.copy(box = box) else it })
    }

    fun add(kind: Int) {
        val design = _screen.value.design
        val id = nextId(design)
        val (w, h) = when (kind) {
            Part.TEXT -> 110 to 36
            Part.LINE -> 100 to 3
            Part.OVAL, Part.TRIANGLE -> 50 to 50
            else -> 80 to 50
        }
        // Iets verschoven, zodat nieuwe onderdelen niet precies op elkaar liggen.
        val shift = design.parts.size % 5 * 6
        val box = Box((design.width - w) / 2 + shift, (design.height - h) / 2 + shift, w, h)
        val part = Part(id, kind, box, fill = if (kind == Part.TEXT) Part.NONE else Part.RED)
        selectedId = id
        edit { it.copy(parts = it.parts + part) }
    }

    fun duplicatePart() {
        val design = _screen.value.design
        val at = design.parts.indexOfFirst { it.id == selectedId }
        if (at < 0) return
        val source = design.parts[at]
        val box = PartGeometry.keepVisible(
            source.box.copy(x = source.box.x + 8, y = source.box.y + 8), design.width, design.height,
        )
        val copy = source.copy(id = nextId(design), box = box)
        selectedId = copy.id
        edit { it.copy(parts = it.parts.toMutableList().apply { add(at + 1, copy) }) }
    }

    fun removePart() = edit { d -> d.copy(parts = d.parts.filter { it.id != selectedId }) }

    /** Eén laag naar voren (1) of naar achteren (-1). */
    fun shiftLayer(by: Int) = edit { d ->
        val from = d.parts.indexOfFirst { it.id == selectedId }
        val to = from + by
        if (from < 0 || to !in d.parts.indices) d
        else d.copy(parts = d.parts.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun orderLayers(ids: List<Int>) = edit { d -> d.copy(parts = d.parts.sortedBy { ids.indexOf(it.id) }) }

    fun turnTag() = edit { d ->
        val turned = d.copy(rotation = (d.rotation + 1) % 4, offsetX = 0f, offsetY = 0f)
        val parts = if (d.parts == afterTurn) beforeTurn else d.parts.map {
            PartGeometry.refit(it, d.width, d.height, turned.width, turned.height)
        }
        beforeTurn = d.parts
        afterTurn = parts
        turned.copy(parts = parts)
    }

    private fun nextId(design: Design) = (design.parts.maxOfOrNull { it.id } ?: 0) + 1

    fun movePhoto(dx: Float, dy: Float, zoom: Float, gesture: Int) = edit("foto$gesture") {
        val z = (it.zoom * zoom).coerceIn(0.2f, 10f)
        val change = z / it.zoom
        // De foto blijft altijd voor een deel in beeld.
        val limit = max(1f, z)
        it.copy(
            zoom = z,
            offsetX = (it.offsetX * change + dx).coerceIn(-limit, limit),
            offsetY = (it.offsetY * change + dy).coerceIn(-limit, limit),
        )
    }
    fun setPhoto(uri: Uri) {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    decode(uri)
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
            }
            if (loaded == null) {
                _messages.send(R.string.error_photo)
            } else {
                remember()
                photo = loaded
                _screen.value = draw(_screen.value.design.copy(zoom = 1f, offsetX = 0f, offsetY = 0f))
            }
        }
    }

    fun removePhoto() {
        remember()
        photo = null
        _screen.value = draw(_screen.value.design)
    }

    fun open(id: String) {
        viewModelScope.launch {
            val (design, picture) = withContext(Dispatchers.IO) {
                esl.designs.load(id) to esl.designs.loadPhoto(id)
            }
            if (design == null) {
                _messages.send(R.string.error_open)
            } else {
                clearHistory()
                photo = picture
                savedDesign = design
                savedPhoto = picture
                _screen.value = draw(design)
            }
        }
    }

    fun save(name: String, asNew: Boolean) {
        val design = _screen.value.design.let { it.copy(name = name, id = if (asNew) null else it.id) }
        val picture = photo
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    esl.designs.save(design, picture)
                } catch (_: IOException) {
                    null
                }
            }
            if (saved == null) {
                _messages.send(R.string.error_save)
            } else {
                savedDesign = saved
                savedPhoto = picture
                _screen.value = draw(_screen.value.design.copy(id = saved.id, name = saved.name))
                _messages.send(R.string.saved)
            }
        }
    }

    /** Hernoemen en verwijderen gebeurt op het andere scherm; neem dat hier over. */
    fun syncWithStore() {
        val id = _screen.value.design.id ?: return
        viewModelScope.launch {
            val stored = withContext(Dispatchers.IO) { esl.designs.load(id) }
            if (_screen.value.design.id != id) return@launch
            savedDesign = savedDesign.copy(id = stored?.id, name = stored?.name.orEmpty())
            _screen.value = draw(_screen.value.design.copy(id = stored?.id, name = stored?.name.orEmpty()))
            if (stored == null) savedDesign = Design()
        }
    }

    fun send() = tags.sendImage(DesignRenderer.encode(_screen.value.design, photo))

    private fun draw(design: Design): Screen {
        val result = DesignRenderer.render(design, photo)
        val selected = design.parts.find { it.id == selectedId }
        return Screen(
            design, photo != null, result.bitmap, result.ink, result.overflow, selected, history.isNotEmpty(),
        )
    }

    private fun decode(uri: Uri): Bitmap {
        val source = ImageDecoder.createSource(esl.contentResolver, uri)
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val largest = max(info.size.width, info.size.height)
            if (largest > MAX_PHOTO) {
                decoder.setTargetSize(
                    (info.size.width * MAX_PHOTO / largest).coerceAtLeast(1),
                    (info.size.height * MAX_PHOTO / largest).coerceAtLeast(1),
                )
            }
        }
        // Doorzichtige delen worden wit, net als het scherm van de tag.
        val flat = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply {
            drawColor(Color.WHITE)
            drawBitmap(decoded, 0f, 0f, null)
        }
        return flat
    }

    private companion object {
        const val MAX_PHOTO = 1024
        const val MAX_STEPS = 30
    }
}