package com.example.eslschrijver

import android.app.Application
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Design
import com.example.eslschrijver.design.DesignRenderer
import com.example.eslschrijver.design.Format
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PixelMapper
import com.example.eslschrijver.ui.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Ontwerpen voor de grote tag, en ontwerpen die op een ander formaat moeten passen. */
@RunWith(AndroidJUnit4::class)
class LargeDesignTest {

    @Test
    fun formatSurvivesSavingAndOldDesignsAreSmall() {
        val d = Design(id = "a", format = Format.LARGE, parts = listOf(Part(1, Part.OVAL, Box(5, 5, 390, 290), fill = 0)))
        assertEquals(d, Design.fromJson("a", d.toJson()))
        assertEquals(Format.SMALL, Design.fromJson("a", """{"name":"Oud","parts":[]}""").format)
    }

    @Test
    fun otherFormatGetsWhiteEdges() {
        // Een onderdeel en een foto die buiten het ontwerp steken, mogen niet in de witte randen komen.
        val photo = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(PixelMapper.BLACK) }
        for (format in Format.entries) for (rotation in 0..3) {
            val d = Design(
                format = format, rotation = rotation,
                parts = listOf(Part(1, Part.RECTANGLE, Box(-50, -50, 120, 120), fill = Part.RED)),
            )
            val area = d.areaOn(format.other)
            val width = d.copy(format = format.other).width
            val pixels = DesignRenderer.pixelsFor(format.other, d, photo, emptyMap())
            var red = 0
            val holes = mutableListOf<Pair<Int, Int>>()
            for (i in pixels.indices) {
                val inside = i % width - area.x in 0 until area.w && i / width - area.y in 0 until area.h
                if (!inside) assertEquals(PixelMapper.WHITE, pixels[i])
                else if (pixels[i] == PixelMapper.WHITE) holes += i % width - area.x to i / width - area.y
                if (pixels[i] == PixelMapper.RED) red++
            }
            // Door afronding mag alleen de buitenste rij of kolom, naast de rand, wit zijn.
            assertTrue("$format $rotation: $holes", holes.all { (x, y) -> x == 0 || y == 0 || x == area.w - 1 || y == area.h - 1 })
            assertTrue(red > 100)
        }
    }

    @Test
    fun sameFormatIsSentAsShown() {
        for (format in Format.entries) {
            val d = Design(format = format, parts = listOf(Part(1, Part.TEXT, Box(0, 0, 200, 100), text = "Proef")))
            val shown = DesignRenderer.render(d, null).bitmap
            val pixels = IntArray(shown.width * shown.height)
            shown.getPixels(pixels, 0, shown.width, 0, 0, shown.width, shown.height)
            assertTrue(pixels.contentEquals(DesignRenderer.pixelsFor(format, d, null, emptyMap())))
        }
    }

    @Test
    fun textThatFitsKeepsFitting() {
        val small = Design(parts = listOf(Part(1, Part.TEXT, Box(10, 10, 180, 60), text = "Twee regels tekst op de tag", textSize = 24)))
        assertTrue(DesignRenderer.render(small, null).overflow.isEmpty())
        assertTrue(DesignRenderer.render(small.convert(Format.LARGE), null).overflow.isEmpty())
    }

    @Test
    fun switchingFormatCanBeUndone() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
            val model = MainViewModel(app)
            model.startNew(Format.LARGE)
            assertEquals(400, model.screen.value.preview.width)
            assertEquals(false, model.hasUnsavedChanges)
            model.add(Part.RECTANGLE)
            assertEquals(128, model.screen.value.design.parts[0].box.w)
            val before = model.screen.value.design
            model.switchFormat()
            assertEquals(250, model.screen.value.preview.width)
            model.undo()
            assertEquals(before, model.screen.value.design)
        }
    }
}
