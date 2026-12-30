package com.example.eslschrijver.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.PopupMenu
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.eslschrijver.R
import com.example.eslschrijver.ble.BluetoothGate
import com.example.eslschrijver.ble.LedColor
import com.example.eslschrijver.ble.KnownTag
import com.example.eslschrijver.ble.TagManager
import com.example.eslschrijver.ble.TagProgress
import com.example.eslschrijver.ble.TagState
import com.example.eslschrijver.databinding.ActivityMainBinding
import com.example.eslschrijver.design.Codes
import com.example.eslschrijver.design.DateText
import com.example.eslschrijver.design.DesignRenderer
import com.example.eslschrijver.design.Format
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PartGeometry
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var views: ActivityMainBinding
    private val model: MainViewModel by viewModels()
    private val gate = BluetoothGate(this)
    private lateinit var layers: LayerList
    private lateinit var tagList: TagList

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::usePicture)
    }

    private val chooseDesign = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val id = it.data?.getStringExtra(DesignsActivity.EXTRA_ID)
        if (it.resultCode == RESULT_OK && id != null) openDesign(id) else model.syncWithStore()
    }

    /** Met Terug stop je met tekenen in plaats van met de app. */
    private val stopDrawing: OnBackPressedCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showDrawing(false)
    }
    private var penColor = Part.BLACK

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        views = ActivityMainBinding.inflate(layoutInflater)
        setContentView(views.root)
        ViewCompat.setOnApplyWindowInsetsListener(views.main) { v, insets ->
            val space = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(space.left, space.top, space.right, space.bottom)
            insets
        }
        setUpControls()
        setUpDrawing()
        onBackPressedDispatcher.addCallback(this, stopDrawing)
        observe()
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::usePicture)
    }

    private fun usePicture(uri: Uri) = if (model.advanced) model.addPicture(uri) else model.setPhoto(uri)

    private fun setUpControls() = with(views) {
        toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.action_designs -> chooseDesign.launch(Intent(this@MainActivity, DesignsActivity::class.java))
                R.id.action_projects -> openProjects()
                R.id.action_format -> model.switchFormat()
                R.id.action_advanced -> {
                    model.switchAdvanced(!it.isChecked)
                    showMessage(if (model.advanced) R.string.advanced_on else R.string.advanced_off)
                }
            }
            true
        }
        scanButton.setOnClickListener { gate.run { ScanDialog(this@MainActivity, model.tags).show() } }

        addTextButton.setOnClickListener {
            model.add(Part.TEXT)
            textInput.requestFocus()
            WindowCompat.getInsetsController(window, textInput).show(WindowInsetsCompat.Type.ime())
        }
        addShapeButton.setOnClickListener { button ->
            PopupMenu(this@MainActivity, button).apply {
                val names = resources.getStringArray(R.array.part_kinds)
                for (kind in Part.RECTANGLE..Part.TRIANGLE) menu.add(0, kind, kind, names[kind])
                if (model.advanced) for (kind in Part.STAR..Part.HEXAGON) menu.add(0, kind, kind, names[kind])
                setOnMenuItemClickListener {
                    model.add(it.itemId)
                    true
                }
                show()
            }
        }
        slotGroup.onChoice { i -> model.slot = i + 1 }
        slotShow.setOnClickListener { gate.run { model.tags.showSlot(model.slot) } }
        this@MainActivity.tagList = TagList(this@MainActivity, views.tagList, model.tags.store)
        layers = LayerList(layerList, model::select, model::orderLayers)
        layerUpButton.setOnClickListener { model.shiftLayer(1) }
        layerDownButton.setOnClickListener { model.shiftLayer(-1) }
        turnPartButton.setOnClickListener { model.screen.value.selected?.let { model.turnPart(it.id, it.degrees + 90) } }
        copyPartButton.setOnClickListener { model.duplicatePart() }
        deletePartButton.setOnClickListener { model.removePart() }

        textInput.doAfterTextChanged { text ->
            model.editPart("tekst") { if (it.isText) it.copy(text = text.toString()) else it }
        }
        sizeSlider.onDrag { size -> model.editPart("letter") { it.copy(textSize = size) } }
        sizeSlider.setLabelFormatter { it.toInt().toString() }
        // Een eigen kleur komt uit de kleurkiezer; de knop Eigen zelf verandert niets.
        colorGroup.onChoice { i -> if (i <= Part.WHITE) model.editPart { if (it.isText) it.copy(textColor = i) else it } }
        colorOwn.setOnClickListener { pickColor({ it.textColor }) { part, color -> part.copy(textColor = color) } }
        fillOwn.setOnClickListener { pickColor({ it.fill }) { part, color -> part.copy(fill = color) } }
        strokeOwn.setOnClickListener { pickColor({ it.stroke }) { part, color -> part.copy(stroke = color) } }
        fontGroup.onChoice { i -> model.editPart { if (it.isText) it.copy(font = i) else it } }
        horizontalGroup.onChoice { i -> model.editPart { if (it.isText) it.copy(horizontal = i) else it } }
        verticalGroup.onChoice { i -> model.editPart { if (it.isText) it.copy(vertical = i) else it } }
        boldSwitch.setOnCheckedChangeListener { _, on ->
            model.editPart { if (it.isText) it.copy(bold = on) else it }
        }

        // De eerste knop is Geen; een vorm zonder vulling en rand zou onzichtbaar zijn.
        fillGroup.onChoice { i ->
            if (i - 1 <= Part.WHITE) model.editPart {
                val hidden = i - 1 == Part.NONE && it.stroke == Part.NONE
                if (it.isText) it else it.copy(fill = i - 1, stroke = if (hidden) Part.BLACK else it.stroke)
            }
        }
        strokeGroup.onChoice { i ->
            if (i - 1 <= Part.WHITE) model.editPart {
                val hidden = i - 1 == Part.NONE && it.fill == Part.NONE
                if (it.isText) it else it.copy(stroke = i - 1, fill = if (hidden) Part.BLACK else it.fill)
            }
        }
        strokeWidthSlider.onDrag { size -> model.editPart("rand") { it.copy(strokeWidth = size) } }
        widthSlider.onDrag { size ->
            model.editPart("breedte") { it.copy(box = PartGeometry.withSize(it.box, size, it.box.h)) }
        }
        heightSlider.onDrag { size ->
            model.editPart("hoogte") { it.copy(box = PartGeometry.withSize(it.box, it.box.w, size)) }
        }
        angleSlider.onDrag { degrees ->
            model.screen.value.selected?.let { model.turnPart(it.id, PartGeometry.snapAngle(degrees), "schuif${it.id}") }
        }
        addStickerButton.setOnClickListener { askSticker(model::addSticker) }
        addCodeButton.setOnClickListener { button ->
            PopupMenu(this@MainActivity, button).apply {
                resources.getStringArray(R.array.code_choices).forEachIndexed { i, name -> menu.add(0, i, i, name) }
                setOnMenuItemClickListener {
                    if (it.itemId == 1) askWifi { text -> model.addCode(Codes.QR, text) } else {
                        model.addCode(if (it.itemId == 0) Codes.QR else it.itemId - 1)
                        codeInput.requestFocus()
                        WindowCompat.getInsetsController(window, codeInput).show(WindowInsetsCompat.Type.ime())
                    }
                    true
                }
                show()
            }
        }
        codeInput.doAfterTextChanged { text ->
            model.editPart("code") { if (it.kind == Part.CODE) it.copy(text = text.toString()) else it }
        }
        gridSwitch.setOnCheckedChangeListener { _, on -> model.switchGrid(on) }
        lockSwitch.setOnCheckedChangeListener { _, on -> model.editPart { it.copy(locked = on) } }
        placeButton.setOnClickListener { model.screen.value.selected?.let { askPlace(it, model::placeExactly) } }
        groupButton.setOnClickListener {
            val screen = model.screen.value
            screen.selected?.let { askGroup(screen.design.parts, it, model::setGroup) }
        }
        dateButton.setOnClickListener { button ->
            PopupMenu(this@MainActivity, button).apply {
                resources.getStringArray(R.array.date_choices).forEachIndexed { i, name -> menu.add(0, i, i, name) }
                setOnMenuItemClickListener {
                    val text = textInput.text ?: return@setOnMenuItemClickListener false
                    val from = minOf(textInput.selectionStart, textInput.selectionEnd).coerceAtLeast(0)
                    val to = maxOf(textInput.selectionStart, textInput.selectionEnd).coerceAtLeast(0)
                    text.replace(from, to, DateText.TOKENS[it.itemId])
                    true
                }
                show()
            }
        }
        effectGroup.onChoice { i -> model.editPart { if (it.isText) it.copy(effect = i) else it } }
        effectColorGroup.onChoice { i ->
            if (i <= Part.WHITE) model.editPart { if (it.isText) it.copy(effectColor = i) else it }
        }
        effectOwn.setOnClickListener { pickColor({ it.effectColor }) { part, color -> part.copy(effectColor = color) } }
        // Rond het midden klikt de schuif vast op rechte tekst.
        arcSlider.onDrag { v -> model.editPart("boog") { it.copy(arc = if (v in -9..9) 0 else v) } }
        fillScreenButton.setOnClickListener { model.fillScreen() }
        maskButton.setOnClickListener { button ->
            PopupMenu(this@MainActivity, button).apply {
                MASKS.forEachIndexed { i, mask -> menu.add(0, mask, i, maskName(mask)) }
                setOnMenuItemClickListener { item ->
                    model.editLook { it.copy(mask = item.itemId) }
                    true
                }
                show()
            }
        }
        patternGroup.onChoice { i -> model.editLook { it.copy(pattern = i) } }
        brightnessSlider.onDrag { v -> model.editLook("licht") { it.copy(brightness = v) } }
        contrastSlider.onDrag { v -> model.editLook("contrast") { it.copy(contrast = v) } }
        pictureRedSwitch.setOnCheckedChangeListener { _, on -> model.editLook { it.copy(red = on) } }
        mirrorSwitch.setOnCheckedChangeListener { _, on -> model.editLook { it.copy(mirror = on) } }
        invertSwitch.setOnCheckedChangeListener { _, on -> model.editLook { it.copy(invert = on) } }

        for (button in listOf(photoButton, addPictureButton)) button.setOnClickListener {
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        removePhotoButton.setOnClickListener { model.removePhoto() }
        ditherSwitch.setOnCheckedChangeListener { _, on -> model.edit { it.copy(dither = on) } }
        photoRedSwitch.setOnCheckedChangeListener { _, on -> model.edit { it.copy(photoRed = on) } }
        preview.onTransform = model::movePhoto
        preview.onSelect = model::select
        preview.onPlace = model::place
        preview.onTurn = { id, degrees, gesture -> model.turnPart(id, degrees, "$gesture") }

        newButton.setOnClickListener { startNew() }
        undoButton.setOnClickListener { model.undo() }
        rotateButton.setOnClickListener { model.turnTag() }
        saveButton.setOnClickListener { save() }
        sendButton.setOnClickListener { gate.run(model::send) }
        status.retryButton.setOnClickListener { gate.run(model.tags::retry) }

        ledHeader.setOnClickListener { showLed(!ledContent.isVisible) }
        val ledSliders = listOf(ledRed, ledGreen, ledBlue)
        ledSliders.forEach {
            it.addOnChangeListener { _, _, _ -> showLedColor() }
            it.setLabelFormatter { v -> getString(if (v > 0) R.string.on else R.string.off) }
        }
        ledStart.setOnClickListener {
            val steady = ledMode.checkedButtonId == R.id.led_steady
            val color = ledColor()
            gate.run { model.tags.startLed(color, steady) }
        }
        ledProgramButton.setOnClickListener { startActivity(Intent(this@MainActivity, LedActivity::class.java)) }
        ledStop.setOnClickListener {
            gate.run { model.tags.stopLed() }
        }
    }

    private fun setUpDrawing() = with(views) {
        drawButton.setOnClickListener { showDrawing(true) }
        drawCancel.setOnClickListener { showDrawing(false) }
        drawUndo.setOnClickListener {
            preview.strokes = preview.strokes?.dropLast(1)
            showPen()
        }
        drawDone.setOnClickListener {
            val strokes = preview.strokes.orEmpty()
            showDrawing(false)
            if (strokes.isNotEmpty()) model.addDrawing(strokes, penColor, penSlider.value.toInt())
        }
        penGroup.onChoice { i -> if (i <= Part.WHITE) setPen(i) }
        penOwn.setOnClickListener { askColor(penColor, onClose = { setPen(penColor) }, onPick = ::setPen) }
        penSlider.onDrag { showPen() }
        preview.onStrokes = ::showPen
    }

    private fun setPen(color: Int) {
        penColor = color
        views.penGroup.choose(color)
        showPen()
    }

    private fun showPen() = with(views) {
        val width = penSlider.value.toInt()
        penLabel.text = getString(R.string.pen_width, width)
        preview.penColor = DesignRenderer.color(penColor)
        preview.penWidth = width
        preview.invalidate()
        drawUndo.isEnabled = !preview.strokes.isNullOrEmpty()
        drawDone.isEnabled = drawUndo.isEnabled
    }

    private fun showDrawing(on: Boolean): Unit = with(views) {
        preview.strokes = if (on) emptyList() else null
        drawPanel.isVisible = on
        for (view in listOf(previewBar, contentScroll, bottomBar)) view.isVisible = !on
        stopDrawing.isEnabled = on
        showPen()
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        showLed(savedInstanceState?.getBoolean(KEY_LED) == true)
        showLedColor()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_LED, views.ledContent.isVisible)
    }

    private fun observe() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.screen.collect(::showDesign) }
                launch {
                    val tags = model.tags
                    combine(tags.store.tags, tags.progress, tags.state, ::Triple).collect { (known, progress, state) ->
                        showTags(known, progress, state)
                    }
                }
                launch {
                    model.messages.collect(::showMessage)
                }
            }
        }
    }

    private fun showMessage(text: Int) =
        Snackbar.make(views.main, text, Snackbar.LENGTH_LONG).setAnchorView(views.saveButton).show()

    private fun maskName(mask: Int) =
        if (mask == Part.NONE) getString(R.string.none) else resources.getStringArray(R.array.part_kinds)[mask]

    private fun pickColor(current: (Part) -> Int, change: (Part, Int) -> Part) {
        val part = model.screen.value.selected ?: return
        // Ook na Annuleren moet de knop van de echte kleur weer aan staan.
        askColor(current(part), onClose = { showPart(model.screen.value) }) { color ->
            model.editPart { change(it, color) }
        }
    }

    private fun showTags(
        known: List<KnownTag>, progress: Map<String, TagProgress>, state: TagState,
    ) = with(views) {
        val idle = state !is TagState.Busy
        val chosen = known.count { it.selected }
        this@MainActivity.tagList.show(known, progress, idle)
        status.show(state)
        scanButton.isEnabled = idle
        sendButton.isEnabled = idle && chosen > 0
        sendButton.text = if (chosen > 1) getString(R.string.send_count, chosen) else getString(R.string.send)
        // Een brandend lampje moet altijd uit kunnen, ook als de vinkjes zijn weggehaald.
        ledStop.isEnabled = idle && (chosen > 0 || state is TagState.Lit)
        ledWarning.text = getString(R.string.led_too_many, TagManager.MAX_PARALLEL)
        ledWarning.isVisible = chosen > TagManager.MAX_PARALLEL
        ledLarge.isVisible = known.any { it.selected && it.format == Format.LARGE }
        slotShow.isEnabled = idle
        showFormatHelp()
        showLedColor()
    }

    /** Alles in de lijst met tags wat ook van het ontwerp of van Advanced mode afhangt. */
    private fun showFormatHelp() = with(views) {
        val known = model.tags.store.tags.value
        val chosen = known.filter { it.selected }
        val screen = model.screen.value
        tagText.setText(
            when {
                known.isEmpty() -> R.string.no_tag
                chosen.any { it.format != screen.design.format } -> R.string.tags_help_fit
                else -> R.string.tags_help
            }
        )
        slotPanel.isVisible = screen.advanced && chosen.any { it.format == Format.LARGE }
        if (slotPanel.isVisible) slotGroup.choose(model.slot - 1)
    }

    private fun showDesign(screen: MainViewModel.Screen) = with(views) {
        val d = screen.design
        toolbar.subtitle = d.name.ifEmpty { null }
        // Staand is de tag smal en hoog; dan is meer hoogte nodig om iets te kunnen verslepen.
        val large = d.format == Format.LARGE
        val previewHeight = when {
            d.rotation % 2 == 1 -> 320
            large -> 260
            else -> 190
        }.let { (it * resources.displayMetrics.density).toInt() }
        if (preview.layoutParams.height != previewHeight) {
            preview.updateLayoutParams { height = previewHeight }
        }
        preview.show(
            screen.preview, d.rotation, d.parts, screen.ink, screen.selected?.id, screen.advanced && screen.grid,
            barcode = !large,
        )
        showFormatHelp()
        undoButton.isEnabled = screen.canUndo
        layers.show(d.parts, screen.selected?.id)
        partsHelp.isVisible = screen.selected == null
        partsHelp.setText(if (screen.advanced) R.string.parts_help_advanced else R.string.parts_help)
        toolbar.menu.findItem(R.id.action_advanced).isChecked = screen.advanced
        toolbar.menu.findItem(R.id.action_format).setTitle(if (large) R.string.make_small else R.string.make_large)
        advancedAdd.isVisible = screen.advanced
        advancedAddMore.isVisible = screen.advanced
        gridSwitch.isChecked = screen.grid
        photoCard.isVisible = !screen.advanced
        ledProgramButton.isVisible = screen.advanced
        preview.twistable = screen.advanced
        showPart(screen)
        preview.movable = screen.hasPhoto
        photoButton.setText(if (screen.hasPhoto) R.string.other_photo else R.string.choose_photo)
        removePhotoButton.isVisible = screen.hasPhoto
        photoOptions.isVisible = screen.hasPhoto
        ditherSwitch.isChecked = d.dither
        photoRedSwitch.isChecked = d.photoRed
        orientationText.text = getString(
            R.string.format_line, getString(if (large) R.string.format_large else R.string.format_small),
            resources.getStringArray(R.array.orientations)[d.rotation],
        )
    }

    private fun showPart(screen: MainViewModel.Screen) = with(views) {
        val part = screen.selected
        partPanel.isVisible = part != null
        if (part == null) return@with
        partTitle.text = part.label(this@MainActivity)
        val at = screen.design.parts.indexOf(part)
        layerUpButton.isEnabled = at < screen.design.parts.lastIndex
        layerDownButton.isEnabled = at > 0
        widthLabel.text = getString(R.string.width, part.box.w)
        heightLabel.text = getString(R.string.height, part.box.h)
        widthSlider.showSize(part.box.w, screen.design.format.longSide)
        heightSlider.showSize(part.box.h, screen.design.format.longSide)
        // Wat vaststaat of in een groep zit, moet ook zonder Advanced weer los kunnen.
        placeButton.isVisible = screen.advanced
        groupButton.isVisible = screen.advanced || part.group != 0
        lockSwitch.isVisible = screen.advanced || part.locked
        lockSwitch.isChecked = part.locked
        for (view in listOf(widthSlider, heightSlider, angleSlider, turnPartButton, placeButton, fillScreenButton)) {
            view.isEnabled = !screen.isLocked
        }
        codePanel.isVisible = part.kind == Part.CODE
        anglePanel.isVisible = screen.advanced
        angleLabel.text = getString(R.string.angle_value, part.degrees)
        angleSlider.value = part.degrees.toFloat()
        colorOwn.isVisible = screen.advanced || part.textColor >= Part.CUSTOM
        fillOwn.isVisible = screen.advanced || part.fill >= Part.CUSTOM
        strokeOwn.isVisible = screen.advanced || part.stroke >= Part.CUSTOM
        picturePanel.isVisible = screen.advanced && part.isPicture
        textPanel.isVisible = part.isText
        shapePanel.isVisible = !part.isText && !part.isPicture && part.kind != Part.CODE
        if (part.kind == Part.CODE) {
            if (codeInput.text.toString() != part.text) codeInput.setText(part.text)
            val warning = when {
                part.text.isEmpty() -> R.string.code_empty
                part.id in screen.invalid -> if (part.code == Codes.EAN) R.string.code_ean else R.string.code_invalid
                part.id in screen.overflow -> R.string.code_small
                part.angle != 0 -> R.string.code_tilted
                else -> null
            }
            codeWarning.isVisible = warning != null
            warning?.let(codeWarning::setText)
            return@with
        }
        if (part.isPicture) {
            val look = part.look
            maskButton.text = getString(R.string.mask, maskName(look.mask))
            patternGroup.choose(look.pattern)
            brightnessLabel.text = getString(R.string.brightness_value, look.brightness)
            brightnessSlider.value = look.brightness.toFloat()
            contrastLabel.text = getString(R.string.contrast_value, look.contrast)
            contrastSlider.value = look.contrast.toFloat()
            pictureRedSwitch.isChecked = look.red
            mirrorSwitch.isChecked = look.mirror
            invertSwitch.isChecked = look.invert
            return@with
        }
        if (part.isText) {
            if (textInput.text.toString() != part.text) textInput.setText(part.text)
            sizeSlider.value = sizeSlider.valueFrom
            sizeSlider.valueTo = 100 * screen.design.format.scale
            sizeSlider.value = part.textSize.toFloat().coerceIn(sizeSlider.valueFrom, sizeSlider.valueTo)
            colorGroup.choose(part.textColor)
            fontGroup.choose(part.font)
            horizontalGroup.choose(part.horizontal)
            verticalGroup.choose(part.vertical)
            boldSwitch.isChecked = part.bold
            textWarning.isVisible = part.id in screen.overflow
            dateButton.isVisible = screen.advanced
            effectPanel.isVisible = screen.advanced
            effectGroup.choose(part.effect)
            effectColorGroup.isVisible = part.effect != Part.PLAIN
            effectColorGroup.choose(part.effectColor)
            arcLabel.text = getString(R.string.arc_value, part.arc)
            arcSlider.value = part.arc.toFloat()
        } else {
            val line = part.kind == Part.LINE
            fillLabel.setText(if (line) R.string.line_color else R.string.fill)
            fillNone.isVisible = !line
            val drawing = part.kind == Part.DRAWING
            fillLabel.isVisible = !drawing
            fillGroup.isVisible = !drawing
            strokeNone.isVisible = !drawing
            fillGroup.choose(part.fill + 1)
            strokePanel.isVisible = !line
            strokeGroup.choose(part.stroke + 1)
            strokeWidthPanel.isVisible = part.stroke != Part.NONE
            strokeWidthLabel.text = getString(R.string.stroke_width, part.strokeWidth)
            strokeWidthSlider.value = part.strokeWidth.toFloat().coerceIn(1f, 20f)
        }
    }

    private fun save() {
        val design = model.screen.value.design
        if (design.id == null) {
            askName(R.string.save_title, design.name, R.string.save) { model.save(it, asNew = true) }
        } else {
            askName(
                R.string.save_title, design.name, R.string.update,
                neutral = R.string.save_as_new, onNeutral = { model.save(it, asNew = true) },
            ) { model.save(it, asNew = false) }
        }
    }

    private fun openProjects() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, getString(R.string.projects_url).toUri()))
        } catch (_: ActivityNotFoundException) {
            showMessage(R.string.error_browser)
        }
    }

    private fun startNew() {
        val question = getString(R.string.new_project_format)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.new_project)
            .setMessage(if (model.hasUnsavedChanges) getString(R.string.new_project_text) + "\n\n" + question else question)
            .setNeutralButton(R.string.cancel, null)
            .setNegativeButton(R.string.small) { _, _ -> model.startNew(Format.SMALL) }
            .setPositiveButton(R.string.large) { _, _ -> model.startNew(Format.LARGE) }
            .show()
    }

    private fun openDesign(id: String) {
        if (!model.hasUnsavedChanges) {
            model.open(id)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.unsaved_title)
            .setMessage(R.string.unsaved_text)
            .setNegativeButton(R.string.cancel) { _, _ -> model.syncWithStore() }
            .setPositiveButton(R.string.open) { _, _ -> model.open(id) }
            .show()
    }

    private fun showLed(open: Boolean) {
        views.ledContent.isVisible = open
        views.ledHeader.setIconResource(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more)
        ViewCompat.setStateDescription(
            views.ledHeader, getString(if (open) R.string.expanded else R.string.collapsed)
        )
    }

    private fun ledColor() = LedColor(views.ledRed.value > 0, views.ledGreen.value > 0, views.ledBlue.value > 0)

    private fun showLedColor() = with(views) {
        ledSwatch.setBackgroundColor(
            ledColor().let { Color.rgb(if (it.red) 255 else 0, if (it.green) 255 else 0, if (it.blue) 255 else 0) }
        )
        // Rood doet niets op de grote tag.
        val color = ledColor()
        val visible = color.green || color.blue || color.red && model.tags.store.selected.any { it.format == Format.SMALL }
        ledStart.isEnabled = sendButton.isEnabled && !ledWarning.isVisible && visible
    }

    private fun Slider.onDrag(action: (Int) -> Unit) {
        addOnChangeListener { _, value, fromUser -> if (fromUser) action(value.toInt()) }
    }

    private fun MaterialButtonToggleGroup.onChoice(action: (Int) -> Unit) {
        addOnButtonCheckedListener { group, id, checked ->
            if (checked) action(group.indexOfChild(group.findViewById(id)))
        }
    }

    private fun MaterialButtonToggleGroup.choose(index: Int) = check(getChildAt(index.coerceAtMost(childCount - 1)).id)

    /** Een afbeelding kan veel groter zijn dan het scherm; de schuif groeit dan mee. */
    private fun Slider.showSize(size: Int, screen: Int) {
        value = valueFrom
        valueTo = maxOf(screen, size).toFloat()
        value = size.toFloat()
    }

    private companion object {
        const val KEY_LED = "led_open"
        val MASKS = listOf(Part.NONE, Part.ROUNDED, Part.OVAL, Part.HEART, Part.STAR, Part.HEXAGON)
    }
}