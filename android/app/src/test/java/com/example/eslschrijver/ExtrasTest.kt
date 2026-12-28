package com.example.eslschrijver

import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Codes
import com.example.eslschrijver.design.DateText
import com.example.eslschrijver.design.Drawing
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PartGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.math.abs

class ExtrasTest {
    @Test
    fun codesCheckTheirContent() {
        assertNotNull(Codes.matrix(Codes.QR, "https://example.com"))
        assertNotNull(Codes.matrix(Codes.EAN, "4006381333931"))
        assertNotNull(Codes.matrix(Codes.EAN, "400638133393"))
        assertNull(Codes.matrix(Codes.EAN, "4006381333932"))
        assertNull(Codes.matrix(Codes.EAN, "abc"))
        assertNull(Codes.matrix(Codes.QR, ""))
        assertNull(Codes.matrix(Codes.QR, "x".repeat(5_000)))
        assertNull(Codes.matrix(Codes.CODE_128, "\u20ac"))
    }

    @Test
    fun wifiTextIsEscaped() {
        assertEquals("""WIFI:T:WPA;S:Caf\;e;P:a\:b\\c;;""", Codes.wifi("Caf;e", """a:b\c"""))
        assertEquals("WIFI:T:nopass;S:Gast;;", Codes.wifi("Gast", ""))
    }

    @Test
    fun dateIsFilledIn() {
        val now = LocalDateTime.of(2026, 3, 4, 9, 5)
        assertEquals("04-03-2026 09:05 woensdag", DateText.fill("{datum} {TIJD} {dag}", now))
        assertEquals("{iets}", DateText.fill("{iets}", now))
    }

    @Test
    fun drawingKeepsItsLines() {
        val strokes = listOf(listOf(10f to 20f, 60f to 45f), listOf(30f to 70f))
        val part = Drawing.part(1, strokes, Part.RED, 4)
        assertEquals(Box(10, 20, 50, 50), part.box)
        assertEquals(listOf(listOf(0f to 0f, 1f to 0.5f), listOf(0.4f to 1f)), Drawing.strokes(part.lines))
        assertEquals(emptyList<Any>(), Drawing.strokes("a,b;;x"))
    }

    @Test
    fun groupTurnsAroundItsCenter() {
        val parts = listOf(
            Part(1, Part.RECTANGLE, Box(0, 40, 20, 20)), Part(2, Part.TEXT, Box(80, 40, 20, 20)),
        )
        val quarter = PartGeometry.turnTogether(parts, 90)
        assertEquals(listOf(Box(40, 0, 20, 20), Box(40, 80, 20, 20)), quarter.map { it.box })
        assertEquals(listOf(90, 90), quarter.map { it.degrees })
        val back = PartGeometry.turnTogether(PartGeometry.turnTogether(parts, 33), -33)
        back.zip(parts).forEach { (a, b) -> assertTrue(abs(a.box.x - b.box.x) <= 1 && abs(a.box.y - b.box.y) <= 1) }
    }

    @Test
    fun gridRoundsToTheNearestLine() =
        assertEquals(listOf(-10, 0, 0, 10, 120), listOf(-7, -4, 4, 6, 122).map(PartGeometry::toGrid))
}
