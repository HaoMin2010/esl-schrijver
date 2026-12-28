package com.example.eslschrijver.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.PopupMenu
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
        uri?.let(model::setPhoto)
    }

    private val chooseDesign = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val id = it.data?.getStringExtra(DesignsActivity.EXTRA_ID)
        if (it.resultCode == RESULT_OK && id != null) openDesign(id) else model.syncWithStore()
    }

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
        observe()
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(model::setPhoto)
    }

    private fun setUpControls() = with(views) {
        toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.action_designs) {
                chooseDesign.launch(Intent(this@MainActivity, DesignsActivity::class.java))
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
                setOnMenuItemClickListener {
                    model.add(it.itemId)
                    true
                }
                show()
            }
        }
        this@MainActivity.tagList = TagList(this@MainActivity, views.tagList, model.tags.store)
        layers = LayerList(layerList, model::select, model::orderLayers)
        layerUpButton.setOnClickListener { model.shiftLayer(1) }
        layerDownButton.setOnClickListener { model.shiftLayer(-1) }
        turnPartButton.setOnClickListener { model.editPart(change = PartGeometry::turn) }
        copyPartButton.setOnClickListener { model.duplicatePart() }
        deletePartButton.setOnClickListener { model.removePart() }

        textInput.doAfterTextChanged { text ->
            model.editPart("tekst") { if (it.isText) it.copy(text = text.toString()) else it }
        }
        sizeSlider.onDrag { size -> model.editPart("letter") { it.copy(textSize = size) } }
        sizeSlider.setLabelFormatter { it.toInt().toString() }
        colorGroup.onChoice { i -> model.editPart { if (it.isText) it.copy(textColor = i) else it } }
        fontGroup.onChoice { i -> model.editPart { if (it.isText) it.copy(font = i) else it } }
        horizontalGroup.onChoice { i -> model.editPart { if (it.isText) it.copy(horizontal = i) else it } }
        verticalGroup.onChoice { i -> model.editPart { if (it.isText) it.copy(vertical = i) else it } }
        boldSwitch.setOnCheckedChangeListener { _, on ->
            model.editPart { if (it.isText) it.copy(bold = on) else it }
        }

        // De eerste knop is Geen; een vorm zonder vulling en rand zou onzichtbaar zijn.
        fillGroup.onChoice { i ->
            model.editPart {
                val hidden = i - 1 == Part.NONE && it.stroke == Part.NONE
                if (it.isText) it else it.copy(fill = i - 1, stroke = if (hidden) Part.BLACK else it.stroke)
            }
        }
        strokeGroup.onChoice { i ->
            model.editPart {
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
        photoButton.setOnClickListener {
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        removePhotoButton.setOnClickListener { model.removePhoto() }
        ditherSwitch.setOnCheckedChangeListener { _, on -> model.edit { it.copy(dither = on) } }
        photoRedSwitch.setOnCheckedChangeListener { _, on -> model.edit { it.copy(photoRed = on) } }
        preview.onTransform = model::movePhoto
        preview.onSelect = model::select
        preview.onPlace = model::place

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
        ledStop.setOnClickListener {
            gate.run { model.tags.stopLed() }
        }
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
                    model.messages.collect {
                        Snackbar.make(views.main, it, Snackbar.LENGTH_LONG).setAnchorView(views.saveButton).show()
                    }
                }
            }
        }
    }

    private fun showTags(
        known: List<KnownTag>, progress: Map<String, TagProgress>, state: TagState,
    ) = with(views) {
        val idle = state !is TagState.Busy
        val chosen = known.count { it.selected }
        this@MainActivity.tagList.show(known, progress, idle)
        tagText.setText(if (known.isEmpty()) R.string.no_tag else R.string.tags_help)
        status.show(state)
        scanButton.isEnabled = idle
        sendButton.isEnabled = idle && chosen > 0
        sendButton.text = if (chosen > 1) getString(R.string.send_count, chosen) else getString(R.string.send)
        // Een brandend lampje moet altijd uit kunnen, ook als de vinkjes zijn weggehaald.
        ledStop.isEnabled = idle && (chosen > 0 || state is TagState.Lit)
        ledWarning.text = getString(R.string.led_too_many, TagManager.MAX_PARALLEL)
        ledWarning.isVisible = chosen > TagManager.MAX_PARALLEL
        showLedColor()
    }

    private fun showDesign(screen: MainViewModel.Screen) = with(views) {
        val d = screen.design
        toolbar.subtitle = d.name.ifEmpty { null }
        // Staand is de tag smal en hoog; dan is meer hoogte nodig om iets te kunnen verslepen.
        val previewHeight = ((if (d.rotation % 2 == 0) 190 else 320) * resources.displayMetrics.density).toInt()
        if (preview.layoutParams.height != previewHeight) {
            preview.updateLayoutParams { height = previewHeight }
        }
        preview.show(screen.preview, d.rotation, d.parts, screen.ink, screen.selected?.id)
        undoButton.isEnabled = screen.canUndo
        layers.show(d.parts, screen.selected?.id)
        partsHelp.isVisible = screen.selected == null
        showPart(screen)
        preview.movable = screen.hasPhoto
        photoButton.setText(if (screen.hasPhoto) R.string.other_photo else R.string.choose_photo)
        removePhotoButton.isVisible = screen.hasPhoto
        photoOptions.isVisible = screen.hasPhoto
        ditherSwitch.isChecked = d.dither
        photoRedSwitch.isChecked = d.photoRed
        orientationText.text = resources.getStringArray(R.array.orientations)[d.rotation]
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
        widthSlider.value = part.box.w.toFloat()
        heightSlider.value = part.box.h.toFloat()
        textPanel.isVisible = part.isText
        shapePanel.isVisible = !part.isText
        if (part.isText) {
            if (textInput.text.toString() != part.text) textInput.setText(part.text)
            sizeSlider.value = part.textSize.toFloat().coerceIn(sizeSlider.valueFrom, sizeSlider.valueTo)
            colorGroup.choose(part.textColor)
            fontGroup.choose(part.font)
            horizontalGroup.choose(part.horizontal)
            verticalGroup.choose(part.vertical)
            boldSwitch.isChecked = part.bold
            textWarning.isVisible = part.id in screen.overflow
        } else {
            val line = part.kind == Part.LINE
            fillLabel.setText(if (line) R.string.line_color else R.string.fill)
            fillNone.isVisible = !line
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
        ledStart.isEnabled = sendButton.isEnabled && !ledWarning.isVisible && !ledColor().isOff
    }

    private fun Slider.onDrag(action: (Int) -> Unit) {
        addOnChangeListener { _, value, fromUser -> if (fromUser) action(value.toInt()) }
    }

    private fun MaterialButtonToggleGroup.onChoice(action: (Int) -> Unit) {
        addOnButtonCheckedListener { group, id, checked ->
            if (checked) action(group.indexOfChild(group.findViewById(id)))
        }
    }

    private fun MaterialButtonToggleGroup.choose(index: Int) = check(getChildAt(index).id)

    private companion object {
        const val KEY_LED = "led_open"
    }
}