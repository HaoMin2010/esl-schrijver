package com.example.eslschrijver

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Design
import com.example.eslschrijver.design.DesignRenderer
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PixelMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.test.platform.app.InstrumentationRegistry
import com.example.eslschrijver.design.Shapes
import com.example.eslschrijver.design.DesignStore
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DesignTest {

    private fun render(vararg parts: Part) = DesignRenderer.render(Design(parts = parts.toList()), null).bitmap

    private fun Bitmap.colors() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.toSet()

    @Test
    fun oldDesignBecomesTextBox() {
        val old = """{"name":"Oud","text":"Hallo","textSize":40,"textColor":1,"bold":true,"font":2,
            "horizontal":0,"vertical":2,"rotation":1,"dither":false,"photoRed":true,"zoom":1.5,"offsetX":0.25,"offsetY":0}"""
        val d = Design.fromJson("a", old)
        assertEquals("Oud", d.name)
        assertEquals(1.5f, d.zoom)
        val expected = Part(
            1, Part.TEXT, Box(4, 4, 114, 242), text = "Hallo", textSize = 40, textColor = Part.RED,
            bold = true, font = 2, horizontal = 0, vertical = 2,
        )
        assertEquals(listOf(expected), d.parts)
        assertEquals(emptyList<Part>(), Design.fromJson("a", """{"name":"Leeg","text":""}""").parts)
    }

    @Test
    fun designSurvivesSaving() {
        val d = Design(
            id = "a", name = "Test", rotation = 3,
            parts = listOf(
                Part(4, Part.TRIANGLE, Box(-5, 6, 70, 8), 3, Part.NONE, Part.WHITE, 7),
                Part(2, Part.TEXT, Box(1, 2, 3, 4), text = "Een \"twee\"\ndrie", textSize = 11, bold = true),
            ),
        )
        assertEquals(d, Design.fromJson("a", d.toJson()))
    }

    @Test
    fun shapesFillExactlyTheirBoxInTagColors() {
        val allowed = setOf(PixelMapper.WHITE, PixelMapper.BLACK, PixelMapper.RED)
        for (kind in Part.RECTANGLE..Part.TRIANGLE) for (turn in 0..3) {
            val b = render(Part(1, kind, Box(20, 30, 61, 40), turn, Part.RED, Part.BLACK, 3))
            assertTrue(allowed.containsAll(b.colors()))
            for (y in 0 until b.height) for (x in 0 until b.width) {
                if (x !in 20..80 || y !in 30..69) assertEquals("$kind $turn $x,$y", PixelMapper.WHITE, b.getPixel(x, y))
            }
        }
        val r = render(Part(1, Part.RECTANGLE, Box(20, 30, 61, 40), 0, Part.RED, Part.BLACK, 3))
        assertEquals(PixelMapper.BLACK, r.getPixel(20, 30))
        assertEquals(PixelMapper.BLACK, r.getPixel(80, 69))
        assertEquals(PixelMapper.BLACK, r.getPixel(22, 50))
        assertEquals(PixelMapper.RED, r.getPixel(23, 50))
    }

    @Test
    fun laterPartsLieInFront() {
        val back = Part(1, Part.RECTANGLE, Box(0, 0, 250, 122), fill = Part.RED)
        val text = Part(2, Part.TEXT, Box(10, 10, 200, 80), text = "Hallo", textColor = Part.WHITE, textSize = 40)
        assertTrue(PixelMapper.WHITE in render(back, text).colors())
        assertEquals(setOf(PixelMapper.RED), render(text, back).colors())
    }

    @Test
    fun reportsTextThatDoesNotFit() {
        val part = Part(7, Part.TEXT, Box(10, 10, 60, 20), text = "Dit is veel te lang", textSize = 24)
        val result = DesignRenderer.render(Design(parts = listOf(part)), null)
        assertEquals(setOf(7), result.overflow)
    }

    @Test
    fun advancedPartsSurviveSaving() {
        val look = Part.Look(PixelMapper.DOTS, false, 20, -30, mirror = true, invert = true, mask = Part.HEART)
        val d = Design(
            id = "a", name = "Test",
            parts = listOf(
                Part(1, Part.PICTURE, Box(-300, -90, 900, 600), angle = 33, picture = "sleutel", look = look),
                Part(2, Part.STICKER, Box(1, 2, 30, 40), fill = Part.CUSTOM + 0x808080, sticker = 5),
            ),
        )
        assertEquals(d, Design.fromJson("a", d.toJson()))
    }

    @Test
    fun everyKindAndStickerDrawsAtAnyAngleInTagColors() {
        val allowed = setOf(PixelMapper.WHITE, PixelMapper.BLACK, PixelMapper.RED)
        val shapes = (Part.RECTANGLE..Part.HEXAGON).filter { it != Part.TEXT }.map { it to 0 } +
            (0 until Shapes.stickerCount).map { Part.STICKER to it }
        for ((kind, sticker) in shapes) for (angle in listOf(0, 37, 200)) {
            val part = Part(
                1, kind, Box(80, 30, 60, 60), fill = Part.CUSTOM + 0xCC8866, stroke = Part.BLACK,
                angle = angle, sticker = sticker,
            )
            val colors = render(part).colors()
            assertTrue("$kind $sticker $angle", allowed.containsAll(colors) && PixelMapper.BLACK in colors)
        }
    }

    @Test
    fun pictureKeepsTransparencyMaskAndAngle() {
        val picture = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        for (y in 0 until 40) for (x in 0 until 20) picture.setPixel(x, y, PixelMapper.BLACK)
        val part = Part(2, Part.PICTURE, Box(60, 20, 80, 80), picture = "p")
        val back = Part(1, Part.RECTANGLE, Box(0, 0, 250, 122), fill = Part.RED)
        fun draw(p: Part) = DesignRenderer.render(Design(parts = listOf(back, p)), null, mapOf("p" to picture)).bitmap
        val plain = draw(part)
        assertEquals(PixelMapper.BLACK, plain.getPixel(70, 60))
        assertEquals(PixelMapper.RED, plain.getPixel(130, 60))
        assertEquals(PixelMapper.RED, draw(part.copy(look = Part.Look(mirror = true))).getPixel(70, 60))
        assertEquals(PixelMapper.WHITE, draw(part.copy(look = Part.Look(invert = true))).getPixel(70, 60))
        assertEquals(PixelMapper.BLACK, draw(part.copy(turn = 1)).getPixel(100, 30))
        assertEquals(PixelMapper.RED, draw(part.copy(look = Part.Look(mask = Part.OVAL))).getPixel(62, 22))
    }

    @Test
    fun picturesAreStoredWithTheDesign() {
        val root = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "test-ontwerpen")
        root.deleteRecursively()
        val store = DesignStore(root)
        val picture = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val part = Part(1, Part.PICTURE, Box(0, 0, 8, 8), picture = "p")
        val saved = store.save(Design(name = "A", parts = listOf(part)), null, mapOf("p" to picture))
        assertEquals(setOf("p"), store.loadPictures(saved).keys)
        assertTrue(store.loadPictures(saved).getValue("p").hasAlpha())
        store.duplicate(saved.id!!, "B")
        assertTrue(store.list().all { store.loadPictures(it).size == 1 })
        store.save(saved.copy(parts = emptyList()), null)
        assertEquals(1, java.io.File(root, saved.id!!).list()!!.size)
        root.deleteRecursively()
    }
}
