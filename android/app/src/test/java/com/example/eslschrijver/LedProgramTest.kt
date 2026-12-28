package com.example.eslschrijver

import com.example.eslschrijver.ble.LedBlock
import com.example.eslschrijver.ble.LedBlock.Kind
import com.example.eslschrijver.ble.LedPlayer
import com.example.eslschrijver.ble.LedProgram
import com.example.eslschrijver.ble.LedProgram.Frame
import com.example.eslschrijver.ble.Morse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LedProgramTest {
    private fun color(mask: Int) = LedBlock(Kind.COLOR, mask)
    private fun wait(quarters: Int) = LedBlock(Kind.WAIT, amount = quarters)
    private fun repeat(times: Int) = LedBlock(Kind.REPEAT, amount = times)
    private val off = LedBlock(Kind.OFF)
    private val end = LedBlock(Kind.END)

    @Test
    fun nestedRepeatsUnroll() {
        val p = LedProgram(blocks = listOf(repeat(2), color(1), wait(2), repeat(3), off, end, end, color(4)))
        assertEquals(listOf(0, 1, 1, 1, 2, 1, 0, 0), p.depths())
        val round = listOf(Frame(1, 2), Frame(0, 1), Frame(0, 1), Frame(0, 1))
        assertEquals(round + round + Frame(4, 1), p.frames())
        assertEquals(listOf(color(1), wait(2), repeat(3), off, end, color(4)), p.without(0).blocks)
    }

    @Test
    fun endlessNestingStaysSmall() {
        val deep = List(10) { repeat(50) } + wait(1) + List(10) { end }
        assertTrue(LedProgram(blocks = deep).frames().size <= 5_000)
        val empty = List(30) { repeat(50) } + List(30) { end }
        assertFalse(LedProgram(blocks = empty).isPlayable)
        assertTrue(LedProgram(blocks = List(10) { repeat(50) } + color(1) + List(10) { end }).frames().size <= 5_000)
    }

    @Test
    fun repeatNeedsItsEnd() {
        assertTrue(LedProgram.isValid(listOf(repeat(2), end)))
        assertFalse(LedProgram.isValid(listOf(end, repeat(2))))
        assertFalse(LedProgram.isValid(listOf(repeat(2))))
    }

    @Test
    fun playerLoopsOrStops() {
        val p = LedProgram(blocks = listOf(color(1), wait(2), off, wait(2)))
        val loop = LedPlayer(p, 1)
        assertEquals(listOf(1, 1, 0, 0, 1), listOf(0L, 499L, 500L, 999L, 1_000L).map { loop.colorAt(it, 0) })
        assertEquals(1_500L, loop.endAt(1_200L))
        assertNull(LedPlayer(p.copy(loop = false), 1).colorAt(1_000L, 0))
        assertNull(LedPlayer(LedProgram(), 1).colorAt(0L, 0))
    }

    @Test
    fun walkingLightVisitsEveryTagOnce() {
        val player = LedPlayer(LedProgram(blocks = listOf(color(1), off, color(2), off), walk = true), 3)
        val lit = (0L until 6L).map { n -> (0..2).filter { player.colorAt(n * 500, it) != 0 } }
        assertTrue(lit.all { it.size == 1 })
        assertEquals(setOf(0, 1, 2), lit.take(3).flatten().toSet())
        assertTrue((0..2).all { player.colorAt(250, it) == 0 })
    }

    @Test
    fun randomColorIsTheSameForAllTags() {
        val p = LedProgram(blocks = listOf(color(LedBlock.RANDOM)))
        val a = List(50) { LedPlayer(p, 2).colorAt(it * 250L, 0)!! }
        assertEquals(a, List(50) { LedPlayer(p, 2).colorAt(it * 250L, 1) })
        assertTrue(a.all { it in 1..7 } && a.toSet().size > 3)
    }

    @Test
    fun morseTiming() {
        val sos = Morse.signals("sos")
        assertEquals(listOf(1, 1, 1, 3, 3, 3, 1, 1, 1), sos.filter { it.first }.map { it.second })
        assertEquals(listOf(1, 1, 3, 1, 1, 3, 1, 1, 7), sos.filter { !it.first }.map { it.second })
        assertEquals(Morse.signals("EE"), Morse.signals("é!e"))
        assertEquals(emptyList<Pair<Boolean, Int>>(), Morse.signals(" ?! "))
    }

    @Test
    fun rhythmBecomesBlocks() {
        val blocks = LedProgram.rhythm(listOf(80L, 510L, 60_000L), 4)
        assertEquals(listOf(color(4), wait(1), off, wait(2), color(4), wait(40)), blocks)
    }
}
