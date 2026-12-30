package com.example.eslschrijver.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.PopupMenu
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.eslschrijver.R
import com.example.eslschrijver.ble.BluetoothGate
import com.example.eslschrijver.ble.LedBlock
import com.example.eslschrijver.ble.LedBlock.Kind
import com.example.eslschrijver.ble.LedProgram
import com.example.eslschrijver.ble.TagManager
import com.example.eslschrijver.ble.TagState
import com.example.eslschrijver.databinding.ActivityLedBinding
import com.example.eslschrijver.databinding.DialogMorseBinding
import com.example.eslschrijver.databinding.DialogNumberBinding
import com.example.eslschrijver.databinding.DialogRhythmBinding
import com.example.eslschrijver.design.Format
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Scherm om het lampje met codeblokjes te programmeren. */
class LedActivity : AppCompatActivity() {

    private lateinit var views: ActivityLedBinding
    private val model: LedViewModel by viewModels()
    private val gate = BluetoothGate(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        views = ActivityLedBinding.inflate(layoutInflater)
        setContentView(views.root)
        ViewCompat.setOnApplyWindowInsetsListener(views.main) { v, insets ->
            val space = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(space.left, space.top, space.right, space.bottom)
            insets
        }
        val list = BlockList(views.blockList, ::editBlock, ::deleteBlock) { order ->
            model.edit { it.copy(blocks = order) }
        }
        with(views) {
            toolbar.setNavigationOnClickListener { finish() }
            toolbar.setOnMenuItemClickListener {
                when (it.itemId) {
                    R.id.action_new -> replaceProgram(LedProgram())
                    R.id.action_open -> openProgram()
                    R.id.action_save -> askName(R.string.save_program, model.program.value.name, R.string.save, onPositive = ::save)
                }
                true
            }
            addBlockButton.setOnClickListener(::showBlocks)
            effectButton.setOnClickListener(::showEffects)
            loopSwitch.setOnCheckedChangeListener { _, on -> change { it.copy(loop = on) } }
            walkSwitch.setOnCheckedChangeListener { _, on -> change { it.copy(walk = on) } }
            ledStart.setOnClickListener { gate.run { model.tags.startProgram(model.program.value) } }
            ledStop.setOnClickListener { gate.run { model.tags.stopLed() } }
            status.retryButton.setOnClickListener { gate.run(model.tags::retry) }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.program.collect(list::show) }
                launch {
                    val tags = model.tags
                    combine(model.program, tags.store.tags, tags.state, ::Triple).collect { (program, known, state) ->
                        show(program, known.count { it.selected }, state)
                        views.ledLarge.isVisible = known.any { it.selected && it.format == Format.LARGE }
                    }
                }
            }
        }
    }

    private fun change(action: (LedProgram) -> LedProgram) {
        if (action(model.program.value) != model.program.value) model.edit(action)
    }

    private var shown: Pair<LedProgram, Int>? = null

    private fun show(program: LedProgram, chosen: Int, state: TagState) = with(views) {
        toolbar.subtitle = program.name.ifEmpty { null }
        // Alleen bij een wijziging, anders begint het voorbeeld steeds opnieuw.
        val count = chosen.coerceIn(1, TagManager.MAX_PARALLEL)
        if (shown != program to count) ledPreview.show(program, count)
        shown = program to count
        emptyText.isVisible = program.blocks.isEmpty()
        loopSwitch.isChecked = program.loop
        walkSwitch.isChecked = program.walk
        status.show(state)
        val idle = state !is TagState.Busy
        ledWarning.isVisible = chosen == 0 || chosen > TagManager.MAX_PARALLEL
        ledWarning.text = if (chosen == 0) getString(R.string.error_no_tag)
        else getString(R.string.led_too_many, TagManager.MAX_PARALLEL)
        ledStart.isEnabled = idle && !ledWarning.isVisible && program.isPlayable
        ledStop.isEnabled = idle && (chosen > 0 || state is TagState.Lit)
    }

    /** Vervangt alles, met een knop om dat terug te draaien. */
    private fun replaceProgram(program: LedProgram) {
        val old = model.program.value
        model.set(program)
        if (old.blocks.isNotEmpty()) offerUndo(R.string.program_replaced, old)
    }

    private fun offerUndo(text: Int, old: LedProgram) =
        Snackbar.make(views.main, text, Snackbar.LENGTH_LONG).setAnchorView(views.ledStart)
            .setAction(R.string.undo) { model.set(old) }.show()

    private fun deleteBlock(index: Int) {
        val old = model.program.value
        model.edit { it.without(index) }
        offerUndo(R.string.block_deleted, old)
    }

    private fun save(name: String) {
        val exists = name != model.program.value.name && model.store.list().any { it.name == name }
        if (!exists) return saveNow(name)
        MaterialAlertDialogBuilder(this).setTitle(R.string.replace_title)
            .setMessage(getString(R.string.replace_text, name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.replace) { _, _ -> saveNow(name) }.show()
    }

    private fun saveNow(name: String) {
        model.save(name)
        Snackbar.make(views.main, R.string.program_saved, Snackbar.LENGTH_SHORT).setAnchorView(views.ledStart).show()
    }

    private fun openProgram() {
        val programs = model.store.list()
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.open_program)
            .setNegativeButton(R.string.cancel, null)
        if (programs.isEmpty()) {
            dialog.setMessage(R.string.no_programs).show()
            return
        }
        dialog.setItems(programs.map { it.name }.toTypedArray()) { _, i -> replaceProgram(programs[i]) }
            .setNeutralButton(R.string.delete) { _, _ -> deleteProgram(programs) }.show()
    }

    private fun deleteProgram(programs: List<LedProgram>) {
        MaterialAlertDialogBuilder(this).setTitle(R.string.delete_program)
            .setItems(programs.map { it.name }.toTypedArray()) { _, i ->
                MaterialAlertDialogBuilder(this).setTitle(R.string.delete_program)
                    .setMessage(getString(R.string.delete_text, programs[i].name))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.delete) { _, _ -> model.store.delete(programs[i].name) }.show()
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun showBlocks(anchor: View) {
        PopupMenu(this, anchor).apply {
            listOf(
                R.string.block_color, R.string.block_off, R.string.block_wait, R.string.block_repeat,
                R.string.block_morse, R.string.block_rhythm,
            ).forEachIndexed { i, text -> menu.add(0, i, i, text) }
            setOnMenuItemClickListener {
                when (it.itemId) {
                    0 -> askLedColor { color -> added(LedBlock(Kind.COLOR, color)) }
                    1 -> added(LedBlock(Kind.OFF))
                    2 -> askNumber(LedBlock(Kind.WAIT, amount = 4)) { block -> added(block) }
                    3 -> askNumber(LedBlock(Kind.REPEAT, amount = 3)) { block -> added(block, LedBlock(Kind.END)) }
                    4 -> askMorse(LedBlock(Kind.MORSE, text = "SOS")) { block -> added(block) }
                    5 -> askRhythm()
                }
                true
            }
            show()
        }
    }

    private fun added(vararg blocks: LedBlock) {
        model.add(*blocks)
        views.blockList.post { views.blockList.scrollToPosition(model.program.value.blocks.lastIndex) }
    }

    private fun showEffects(anchor: View) {
        val names = resources.getStringArray(R.array.led_effects)
        PopupMenu(this, anchor).apply {
            names.forEachIndexed { i, name -> menu.add(0, i, i, name) }
            setOnMenuItemClickListener {
                replaceProgram(LedProgram(blocks = EFFECTS[it.itemId], walk = model.program.value.walk))
                true
            }
            show()
        }
    }

    private fun editBlock(index: Int) {
        val block = model.program.value.blocks.getOrNull(index) ?: return
        when (block.kind) {
            Kind.COLOR -> askLedColor { model.replace(index, block.copy(color = it)) }
            Kind.WAIT, Kind.REPEAT -> askNumber(block) { model.replace(index, it) }
            Kind.MORSE -> askMorse(block) { model.replace(index, it) }
            Kind.OFF, Kind.END -> Unit
        }
    }

    private fun askLedColor(onPick: (Int) -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(R.string.block_color)
            .setItems(R.array.led_colors) { _, i -> onPick(i + 1) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun askNumber(block: LedBlock, onPick: (LedBlock) -> Unit) {
        val dialog = DialogNumberBinding.inflate(layoutInflater)
        val wait = block.kind == Kind.WAIT
        with(dialog.numberSlider) {
            valueFrom = if (wait) 1f else 2f
            valueTo = (if (wait) LedBlock.MAX_WAIT else LedBlock.MAX_REPEAT).toFloat()
            value = block.amount.toFloat().coerceIn(valueFrom, valueTo)
            fun picked() = block.copy(amount = value.toInt())
            setLabelFormatter { if (wait) "%.2f".format(it / 4) else it.toInt().toString() }
            dialog.numberText.text = picked().label(this@LedActivity)
            addOnChangeListener { _, _, _ -> dialog.numberText.text = picked().label(this@LedActivity) }
            MaterialAlertDialogBuilder(this@LedActivity)
                .setTitle(if (wait) R.string.block_wait else R.string.block_repeat)
                .setView(dialog.root).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.choose) { _, _ -> onPick(picked()) }.show()
        }
    }

    private fun askMorse(block: LedBlock, onPick: (LedBlock) -> Unit) {
        val dialog = DialogMorseBinding.inflate(layoutInflater)
        var color = block.color
        fun showColor() {
            dialog.morseColor.text = getString(R.string.color_value, ledColorName(color))
        }
        dialog.morseInput.setText(block.text)
        dialog.morseColor.setOnClickListener { askLedColor { color = it; showColor() } }
        showColor()
        MaterialAlertDialogBuilder(this).setTitle(R.string.block_morse).setView(dialog.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.choose) { _, _ ->
                val text = dialog.morseInput.text.toString().trim()
                if (text.isNotEmpty()) onPick(block.copy(text = text, color = color))
            }.show()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun askRhythm() {
        val dialog = DialogRhythmBinding.inflate(layoutInflater)
        // Om en om hoe lang de vinger op en van de knop was.
        val times = mutableListOf<Long>()
        var last = 0L
        dialog.rhythmButton.setOnTouchListener { button, event ->
            val now = SystemClock.elapsedRealtime()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    button.isPressed = true
                    if (last != 0L) times += now - last
                    last = now
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    button.isPressed = false
                    times += now - last
                    last = now
                    val taps = (times.size + 1) / 2
                    dialog.rhythmText.text = resources.getQuantityString(R.plurals.taps, taps, taps)
                }
            }
            true
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.block_rhythm).setView(dialog.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.next) { _, _ ->
                // Na de laatste tik blijft het lampje nog even uit, zodat herhalen hoorbaar opnieuw begint.
                if (times.isNotEmpty()) askLedColor { added(*LedProgram.rhythm(times + 500L, it).toTypedArray()) }
            }.show()
    }

    private companion object {
        fun color(mask: Int, quarters: Int) =
            listOf(LedBlock(Kind.COLOR, mask), LedBlock(Kind.WAIT, amount = quarters))

        fun off(quarters: Int) = listOf(LedBlock(Kind.OFF), LedBlock(Kind.WAIT, amount = quarters))

        fun repeat(times: Int, blocks: List<LedBlock>) =
            listOf(LedBlock(Kind.REPEAT, amount = times)) + blocks + LedBlock(Kind.END)

        /** In de volgorde van R.array.led_effects. */
        val EFFECTS = listOf(
            color(LedBlock.RANDOM, 2),
            repeat(2, color(1, 1) + off(1)) + off(3),
            repeat(2, color(4, 1) + off(1)) + repeat(2, color(1, 1) + off(1)),
            listOf(1, 3, 2, 6, 4, 5).flatMap { color(it, 3) },
        )
    }
}
