package com.example.eslschrijver.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.eslschrijver.EslApp
import com.example.eslschrijver.ble.LedBlock
import com.example.eslschrijver.ble.LedProgram
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class LedViewModel(app: Application) : AndroidViewModel(app) {
    private val esl = app as EslApp
    val tags = esl.tags
    val store = esl.led

    private val _program = MutableStateFlow(store.current)
    val program: StateFlow<LedProgram> = _program

    fun set(program: LedProgram) {
        store.current = program
        _program.value = program
    }

    fun edit(change: (LedProgram) -> LedProgram) = set(change(_program.value))

    fun add(vararg blocks: LedBlock) = edit { it.copy(blocks = it.blocks + blocks) }

    fun replace(index: Int, block: LedBlock) = edit { p ->
        p.copy(blocks = p.blocks.mapIndexed { i, old -> if (i == index) block else old })
    }

    fun save(name: String) {
        edit { it.copy(name = name) }
        store.save(_program.value)
    }
}
