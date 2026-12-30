package com.example.eslschrijver.ui

import android.app.Application
import android.content.Context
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
import com.example.eslschrijver.design.Codes
import com.example.eslschrijver.design.Design
import com.example.eslschrijver.design.DesignRenderer
import com.example.eslschrijver.design.Drawing
import com.example.eslschrijver.design.Format
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PartGeometry
import com.example.eslschrijver.design.PixelMapper
import com.example.eslschrijver.design.Shapes
import com.example.eslschrijver.design.Stroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainViewModel(app: Application) : AndroidViewModel(app) {

    data class Screen(
        val design: Design,
        val hasPhoto: Boolean,
        val preview: Bitmap,
        val ink: Map<Int, Box>,
        val overflow: Set<Int>,
        val invalid: Set<Int>,
        val selected: Part?,
        val canUndo: Boolean,
        val advanced: Boolean,
        val grid: Boolean,
    ) {
        /** Vastgezet, zelf of via een ander onderdeel van de groep. */
        val isLocked get() = selected != null && design.members(selected.id).any { it.locked }
    }

    private class Step(val design: Design, val photo: Bitmap?)

    private val esl = app as EslApp
    val tags = esl.tags

    private val prefs = app.getSharedPreferences("app", Context.MODE_PRIVATE)
    var advanced = prefs.getBoolean(KEY_ADVANCED, false)
        private set

    private var grid = prefs.getBoolean(KEY_GRID, false)

    private var photo: Bitmap? = null

    /** Losse afbeeldingen, ook van onderdelen die met Ongedaan terug kunnen komen. */
    private val pictures = HashMap<String, Bitmap>()
    private var savedDesign = Design()
    private var savedPhoto: Bitmap? = null
    private var selectedId: Int? = null

    /** Telt mee met openen en nieuw, zodat trage taken niet in een ander project terechtkomen. */
    private var project = 0

    private val history = ArrayDeque<Step>()
    private var lastGroup: String? = null
    private var lastEdit = 0L

    /** Onderdelen voor en na de laatste kwartslag, om zonder verlies terug te kunnen draaien. */
    private var beforeTurn: List<Part> = emptyList()
    private var afterTurn: List<Part>? = null

    /** Groep voor en na de laatste vrije draaiing, zodat afrondingen niet optellen. */
    private var beforeSpin: List<Part> = emptyList()
    private var afterSpin: List<Part>? = null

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
        _screen.value = draw(absorbPhoto(step.design.copy(id = current.id, name = current.name)))
    }

    fun switchAdvanced(on: Boolean) {
        advanced = on
        prefs.edit().putBoolean(KEY_ADVANCED, on).apply()
        val unchanged = !hasUnsavedChanges
        val design = absorbPhoto(_screen.value.design)
        if (unchanged) {
            savedDesign = design
            savedPhoto = photo
        }
        _screen.value = draw(design)
    }

    fun switchGrid(on: Boolean) {
        if (on == grid) return
        grid = on
        prefs.edit().putBoolean(KEY_GRID, on).apply()
        _screen.value = draw(_screen.value.design)
    }

    /** In Advanced is de achtergrondfoto een los onderdeel, helemaal achteraan. */
    private fun absorbPhoto(d: Design): Design {
        val picture = photo
        if (!advanced || picture == null) return d
        photo = null
        val cover = max(d.width / picture.width.toFloat(), d.height / picture.height.toFloat()) * d.zoom
        val scale = min(cover, Part.MAX_PICTURE / max(picture.width, picture.height).toFloat())
        val w = (picture.width * scale).roundToInt().coerceAtLeast(1)
        val h = (picture.height * scale).roundToInt().coerceAtLeast(1)
        val box = Box(
            ((d.width - w) / 2f + d.offsetX * d.width).roundToInt(),
            ((d.height - h) / 2f + d.offsetY * d.height).roundToInt(), w, h,
        )
        val look = Part.Look(if (d.dither) PixelMapper.FINE else PixelMapper.NO_PATTERN, d.photoRed)
        val part = Part(nextId(d), Part.PICTURE, box, picture = keep(picture), look = look)
        return d.copy(parts = listOf(part) + d.parts, zoom = 1f, offsetX = 0f, offsetY = 0f)
    }

    private fun keep(picture: Bitmap) = UUID.randomUUID().toString().also { pictures[it] = picture }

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

    /** Bij verplaatsen gaat de hele groep mee; een andere maat geldt alleen voor het onderdeel zelf. */
    fun place(id: Int, box: Box, gesture: Int) = edit("sleep$gesture") { d ->
        val old = d.parts.first { it.id == id }.box
        val moved = if (old.w == box.w && old.h == box.h) d.members(id).map { it.id } else emptyList()
        d.copy(parts = d.parts.map {
            when (it.id) {
                id -> it.copy(box = box)
                in moved -> it.copy(box = it.box.copy(x = it.box.x + box.x - old.x, y = it.box.y + box.y - old.y))
                else -> it
            }
        })
    }

    fun placeExactly(box: Box, degrees: Int) = editPart {
        val d = _screen.value.design
        val size = it.maxSize(d.width, d.height).let { max -> box.copy(w = box.w.coerceIn(1, max), h = box.h.coerceIn(1, max)) }
        PartGeometry.turnTo(it.copy(box = PartGeometry.keepVisible(size, d.width, d.height)), degrees)
    }

    /** Draait een onderdeel; opeenvolgende draaiingen met dezelfde [group] zijn een stap. */
    fun turnPart(id: Int, degrees: Int, group: String? = null) = edit(group?.let { "draai$it" }) { d ->
        val now = d.members(id)
        val start = if (now == afterSpin) beforeSpin else now
        val turned = PartGeometry.turnTogether(start, degrees - start.first { it.id == id }.degrees)
        beforeSpin = start
        afterSpin = turned
        d.copy(parts = d.parts.map { part -> turned.find { it.id == part.id } ?: part })
    }

    /** Maakt een groep van [ids]; met minder dan twee onderdelen vervalt de groep. */
    fun setGroup(ids: Set<Int>) = edit { d ->
        val current = d.parts.find { it.id == selectedId } ?: return@edit d
        val number = if (current.group != 0) current.group else nextGroup(d)
        val parts = d.parts.map {
            if (it.id in ids) it.copy(group = number) else if (it.group == number) it.copy(group = 0) else it
        }
        val sizes = parts.groupingBy { it.group }.eachCount()
        d.copy(parts = parts.map { if (sizes[it.group] == 1) it.copy(group = 0) else it })
    }

    private fun nextGroup(design: Design) = (design.parts.maxOfOrNull { it.group } ?: 0) + 1

    fun editLook(group: String? = null, change: (Part.Look) -> Part.Look) =
        editPart(group) { if (it.isPicture) it.copy(look = change(it.look)) else it }

    /** Laat de gekozen afbeelding het hele scherm vullen. */
    fun fillScreen() {
        val d = _screen.value.design
        editPart { part ->
            val picture = pictures[part.picture] ?: return@editPart part
            val scale = max(d.width / picture.width.toFloat(), d.height / picture.height.toFloat())
            val w = (picture.width * scale).roundToInt().coerceAtMost(Part.MAX_PICTURE)
            val h = (picture.height * scale).roundToInt().coerceAtMost(Part.MAX_PICTURE)
            part.copy(box = Box((d.width - w) / 2, (d.height - h) / 2, w, h), turn = 0, angle = 0)
        }
    }

    fun addPicture(uri: Uri) = load(uri, flatten = false) { picture ->
        val d = _screen.value.design
        val scale = min(d.width * 0.7f / picture.width, d.height * 0.7f / picture.height)
        val w = (picture.width * scale).roundToInt().coerceAtLeast(4)
        val h = (picture.height * scale).roundToInt().coerceAtLeast(4)
        addPart(w, h) { id, box -> Part(id, Part.PICTURE, box, picture = keep(picture)) }
    }

    fun addSticker(sticker: Int) {
        val (w, h) = Shapes.stickerSize(sticker, scaled(48))
        addPart(w, h) { id, box -> Part(id, Part.STICKER, box, fill = Part.BLACK, sticker = sticker) }
    }

    fun addCode(kind: Int, text: String = "") {
        val (w, h) = if (kind == Codes.QR) (if (text.isEmpty()) 75 to 75 else 90 to 90) else 130 to 45
        addPart(scaled(w), scaled(h)) { id, box -> Part(id, Part.CODE, box, text = text, code = kind) }
    }

    fun addDrawing(strokes: List<Stroke>, color: Int, width: Int) {
        val part = Drawing.part(nextId(_screen.value.design), strokes, color, width)
        selectedId = part.id
        edit { it.copy(parts = it.parts + part) }
    }

    fun add(kind: Int) {
        val (w, h) = when (kind) {
            Part.TEXT -> 110 to 36
            Part.LINE -> 100 to 3
            Part.OVAL, Part.TRIANGLE, Part.STAR, Part.HEART, Part.HEXAGON -> 50 to 50
            Part.ARROW -> 70 to 40
            else -> 80 to 50
        }
        addPart(scaled(w), scaled(h)) { id, box ->
            Part(id, kind, box, fill = if (kind == Part.TEXT) Part.NONE else Part.RED, textSize = scaled(24))
        }
    }

    /** Nieuwe onderdelen beginnen op de grote tag even groot in verhouding. */
    private fun scaled(size: Int) = (size * _screen.value.design.format.scale).roundToInt()

    private fun addPart(w: Int, h: Int, create: (id: Int, box: Box) -> Part) {
        val design = _screen.value.design
        // Iets verschoven, zodat nieuwe onderdelen niet precies op elkaar liggen.
        val shift = design.parts.size % 5 * 6
        val box = Box((design.width - w) / 2 + shift, (design.height - h) / 2 + shift, w, h)
        val part = create(nextId(design), box)
        selectedId = part.id
        edit { it.copy(parts = it.parts + part) }
    }

    fun duplicatePart() {
        val design = _screen.value.design
        val sources = design.members(selectedId ?: return)
        if (sources.isEmpty()) return
        val firstId = nextId(design)
        val group = if (sources.size > 1) nextGroup(design) else 0
        val copies = sources.mapIndexed { i, source ->
            val box = PartGeometry.keepVisible(
                source.box.copy(x = source.box.x + 8, y = source.box.y + 8), design.width, design.height,
            )
            source.copy(id = firstId + i, box = box, locked = false, group = group)
        }
        val at = design.parts.indexOf(sources.last()) + 1
        selectedId = copies[sources.indexOfFirst { it.id == selectedId }].id
        edit { it.copy(parts = it.parts.toMutableList().apply { addAll(at, copies) }) }
    }

    /** Verwijdert het gekozen onderdeel met zijn groep. */
    fun removePart() = edit { d -> d.copy(parts = d.parts - d.members(selectedId ?: return@edit d).toSet()) }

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

    /** Wisselt tussen de kleine en de grote tag; alles schaalt mee. */
    fun switchFormat() = edit { d ->
        val next = d.convert(d.format.other, photo?.width ?: 1, photo?.height ?: 1)
        next.copy(zoom = next.zoom.coerceIn(Design.MIN_ZOOM, Design.MAX_ZOOM))
    }

    private fun nextId(design: Design) = (design.parts.maxOfOrNull { it.id } ?: 0) + 1

    fun movePhoto(dx: Float, dy: Float, zoom: Float, gesture: Int) = edit("foto$gesture") {
        val z = (it.zoom * zoom).coerceIn(Design.MIN_ZOOM, Design.MAX_ZOOM)
        val change = z / it.zoom
        // De foto blijft altijd voor een deel in beeld.
        val limit = max(1f, z)
        it.copy(
            zoom = z,
            offsetX = (it.offsetX * change + dx).coerceIn(-limit, limit),
            offsetY = (it.offsetY * change + dy).coerceIn(-limit, limit),
        )
    }

    fun setPhoto(uri: Uri) = load(uri, flatten = true) { picture ->
        remember()
        photo = picture
        _screen.value = draw(_screen.value.design.copy(zoom = 1f, offsetX = 0f, offsetY = 0f))
    }

    private fun load(uri: Uri, flatten: Boolean, use: (Bitmap) -> Unit) {
        val started = project
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    decode(uri, flatten)
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
            }
            if (loaded == null) _messages.send(R.string.error_photo) else if (started == project) use(loaded)
        }
    }

    fun removePhoto() {
        remember()
        photo = null
        _screen.value = draw(_screen.value.design)
    }

    /** Begint met een leeg ontwerp. Tags en instellingen blijven zoals ze zijn. */
    fun startNew(format: Format) {
        project++
        clearHistory()
        photo = null
        savedDesign = Design(format = format)
        savedPhoto = null
        _screen.value = draw(savedDesign)
    }

    fun open(id: String) {
        viewModelScope.launch {
            val (design, picture, parts) = withContext(Dispatchers.IO) {
                val stored = esl.designs.load(id)
                Triple(stored, esl.designs.loadPhoto(id), stored?.let(esl.designs::loadPictures).orEmpty())
            }
            if (design == null) {
                _messages.send(R.string.error_open)
            } else {
                project++
                clearHistory()
                photo = picture
                pictures.clear()
                pictures += parts
                savedDesign = absorbPhoto(design)
                savedPhoto = photo
                _screen.value = draw(savedDesign)
            }
        }
    }

    fun save(name: String, asNew: Boolean) {
        val design = _screen.value.design.let { it.copy(name = name, id = if (asNew) null else it.id) }
        val picture = photo
        val parts = pictures.toMap()
        val started = project
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    esl.designs.save(design, picture, parts)
                } catch (_: IOException) {
                    null
                }
            }
            if (saved == null) {
                _messages.send(R.string.error_save)
            } else {
                if (started == project) {
                    savedDesign = saved
                    savedPhoto = picture
                    _screen.value = draw(_screen.value.design.copy(id = saved.id, name = saved.name))
                }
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

    var slot by esl::slot

    fun send() {
        // Een latere wijziging mag Opnieuw niet veranderen.
        val design = _screen.value.design
        val picture = photo
        val parts = pictures.toMap()
        tags.sendImage(slot) { DesignRenderer.encode(it, design, picture, parts) }
    }

    private fun draw(design: Design): Screen {
        // Bewaar alleen afbeeldingen die in beeld zijn of met Ongedaan terug kunnen komen.
        pictures.keys.retainAll(history.flatMap { it.design.pictures }.toSet() + design.pictures)
        val result = DesignRenderer.render(design, photo, pictures)
        val selected = design.parts.find { it.id == selectedId }
        return Screen(
            design, photo != null, result.bitmap, result.ink, result.overflow, result.invalid, selected,
            history.isNotEmpty(), advanced, grid,
        )
    }

    private fun decode(uri: Uri, flatten: Boolean): Bitmap {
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
        if (!flatten) {
            return if (decoded.config == Bitmap.Config.ARGB_8888) decoded
            else decoded.copy(Bitmap.Config.ARGB_8888, false)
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
        const val KEY_ADVANCED = "advanced"
        const val KEY_GRID = "grid"
    }
}