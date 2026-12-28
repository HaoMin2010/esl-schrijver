package com.example.eslschrijver

import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PartGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.eslschrijver.design.PixelMapper

class PartGeometryTest {

    private val box = Box(50, 30, 80, 40)

    private fun side(hx: Int, hy: Int, dx: Int, dy: Int) =
        PartGeometry.resize(box, hx, hy, dx, dy, 250, 122, proportional = true)

    @Test
    fun movingSnapsToEdgesAndCenter() {
        assertEquals(Box(60, 45, 80, 40), PartGeometry.move(box, 10, 15, 250, 122).box.copy(y = 45))
        val center = PartGeometry.move(box, 33, 13, 250, 122)
        assertEquals(Box(85, 41, 80, 40), center.box)
        assertEquals(125, center.guideX)
        assertEquals(61, center.guideY)
        assertEquals(0, PartGeometry.move(box, -47, 0, 250, 122).box.x)
        assertEquals(170, PartGeometry.move(box, 118, 0, 250, 122).box.x)
        assertNull(PartGeometry.move(box, 10, 0, 250, 122).guideX)
    }

    @Test
    fun partAlwaysStaysReachable() {
        assertEquals(Box(-72, -32, 80, 40), PartGeometry.move(box, -900, -900, 250, 122).box)
        assertEquals(Box(242, 114, 80, 40), PartGeometry.move(box, 900, 900, 250, 122).box)
    }

    @Test
    fun sideHandlesChangeOneDirection() {
        assertEquals(Box(50, 30, 100, 40), side(1, 0, 20, 99).box)
        assertEquals(Box(40, 30, 90, 40), side(-1, 0, -10, 0).box)
        assertEquals(Box(50, 30, 80, 4), side(0, 1, 0, -500).box)
        assertEquals(Box(50, 66, 80, 4), side(0, -1, 0, 500).box)
        val snapped = side(1, 0, 118, 0)
        assertEquals(200, snapped.box.w)
        assertEquals(250, snapped.guideX)
    }

    @Test
    fun cornerKeepsProportions() {
        assertEquals(Box(50, 30, 120, 60), side(1, 1, 40, 20).box)
        assertEquals(Box(10, 10, 120, 60), side(-1, -1, -40, -20).box)
        val free = PartGeometry.resize(box, 1, 1, 10, 35, 250, 122, proportional = false).box
        assertEquals(Box(50, 30, 90, 75), free)
    }

    @Test
    fun fourTurnsGiveTheSamePart() {
        val part = Part(1, Part.TRIANGLE, Box(10, 20, 31, 48))
        val once = PartGeometry.turn(part)
        assertEquals(48, once.box.w)
        assertEquals(1, once.turn)
        assertEquals(part, (1..4).fold(part) { p, _ -> PartGeometry.turn(p) })
    }

    @Test
    fun rotatingTheTagKeepsShapesInProportion() {
        val circle = PartGeometry.refit(Part(1, Part.OVAL, Box(100, 36, 50, 50)), 250, 122, 122, 250).box
        assertEquals(50, circle.w)
        assertEquals(50, circle.h)
        assertEquals(36, circle.x)
        assertEquals(100, circle.y)
        val line = PartGeometry.refit(Part(1, Part.LINE, Box(0, 60, 250, 3)), 250, 122, 122, 250).box
        val small = PartGeometry.refit(Part(1, Part.TEXT, Box(76, 49, 110, 36)), 250, 122, 122, 250).box
        assertEquals(110, small.w)
        assertEquals(36, small.h)
        val full = PartGeometry.refit(Part(1, Part.TEXT, Box(4, 4, 242, 114)), 250, 122, 122, 250).box
        assertEquals(118, full.w)
        assertEquals(234, full.h)
        assertEquals(122, line.w)
        assertEquals(3, line.h)
    }

    @Test
    fun touchesOnlyWhatIsDrawn() {
        val filled = Part(1, Part.RECTANGLE, box, fill = Part.RED)
        assertTrue(PartGeometry.hits(filled, null, 90f, 50f, 2f))
        assertFalse(PartGeometry.hits(filled, null, 140f, 50f, 2f))
        val open = filled.copy(fill = Part.NONE, stroke = Part.BLACK)
        assertFalse(PartGeometry.hits(open, null, 90f, 50f, 2f))
        assertTrue(PartGeometry.hits(open, null, 51f, 50f, 2f))
        val text = Part(1, Part.TEXT, box, text = "a")
        assertFalse(PartGeometry.hits(text, Box(80, 40, 10, 10), 55f, 35f, 2f))
        assertTrue(PartGeometry.hits(text, null, 55f, 35f, 2f))
    }

    @Test
    fun freeAngleKeepsTheCenter() {
        val part = Part(1, Part.STAR, Box(10, 20, 30, 50))
        val tilted = PartGeometry.turnTo(part, 37)
        assertEquals(part.box, tilted.box)
        assertEquals(37, tilted.degrees)
        val quarter = PartGeometry.turnTo(tilted, 90)
        assertEquals(Box(0, 30, 50, 30), quarter.box)
        assertEquals(1, quarter.turn)
        assertEquals(0, quarter.angle)
        assertEquals(part.copy(angle = 100), PartGeometry.turnTo(quarter, 100))
        assertEquals(part, PartGeometry.turnTo(quarter, -360))
        assertEquals(90, PartGeometry.snapAngle(87))
        assertEquals(0, PartGeometry.snapAngle(358))
        assertEquals(52, PartGeometry.snapAngle(52))
    }

    @Test
    fun resizingTiltedPartKeepsTheOtherSideInPlace() {
        val start = Box(100, 40, 40, 20)
        // Bij 45 graden wijst de rechterzijde schuin naar beneden.
        val b = PartGeometry.resize(start, 1, 0, 14, 14, 250, 122, proportional = true, angle = 45).box
        assertEquals(60, b.w)
        assertEquals(20, b.h)
        fun left(box: Box) = PartGeometry.rotate(-box.w / 2f, 0f, 45)
            .let { (x, y) -> box.x + box.w / 2f + x to box.y + box.h / 2f + y }
        assertEquals(left(start).first, left(b).first, 1f)
        assertEquals(left(start).second, left(b).second, 1f)
    }

    @Test
    fun touchFollowsTheAngle() {
        val bar = Part(1, Part.RECTANGLE, Box(50, 45, 100, 10), fill = Part.RED, angle = 45)
        assertTrue(PartGeometry.hits(bar, null, 125f, 75f, 1f))
        assertFalse(PartGeometry.hits(bar, null, 140f, 50f, 1f))
    }

    @Test
    fun stippleKeepsTagColorsAndMixesOthers() {
        fun mixed(color: Int) = IntArray(64 * 64) { color }.also { PixelMapper.stipple(it, 64) }
        for (c in intArrayOf(PixelMapper.WHITE, PixelMapper.BLACK, PixelMapper.RED)) {
            assertEquals(setOf(c), mixed(c).toSet())
        }
        val gray = mixed(0xFF808080.toInt())
        assertEquals(0.5, gray.count { it == PixelMapper.WHITE } / 4096.0, 0.03)
        assertFalse(PixelMapper.RED in gray)
        val pink = mixed(0xFFFF8080.toInt())
        assertEquals(setOf(PixelMapper.WHITE, PixelMapper.RED), pink.toSet())
    }

    @Test
    fun everyPatternGivesOnlyTagColors() {
        val allowed = setOf(PixelMapper.WHITE, PixelMapper.BLACK, PixelMapper.RED)
        for (pattern in PixelMapper.NO_PATTERN..PixelMapper.DOTS) for (red in listOf(true, false)) {
            val pixels = IntArray(4096) { 0xFF000000.toInt() or it * 4099 }
            PixelMapper.quantize(pixels, 64, pattern, red)
            assertTrue(allowed.containsAll(pixels.toSet()))
            if (!red) assertFalse(PixelMapper.RED in pixels)
        }
    }
}
